package com.blinkut.inventory.service;

import com.blinkut.contracts.api.EvalSetupResponse;
import com.blinkut.contracts.api.NearestStoresResponse;
import com.blinkut.contracts.api.ReservationView;
import com.blinkut.contracts.api.ReserveNearestResponse;
import com.blinkut.contracts.api.ReserveResponse;
import com.blinkut.contracts.event.EventTypes;
import com.blinkut.contracts.event.ReleaseReasons;
import com.blinkut.inventory.config.InventoryProperties;
import com.blinkut.inventory.domain.Reservation;
import com.blinkut.inventory.domain.ReservationStatus;
import com.blinkut.inventory.domain.StockItem;
import com.blinkut.inventory.domain.StoreStock;
import com.blinkut.inventory.jdbc.InventoryRepository;
import com.blinkut.inventory.metrics.InventoryMetrics;
import com.blinkut.platform.api.ApiException;
import com.blinkut.platform.auth.AccessTokenService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class InventoryService {

    private final InventoryRepository repository;
    private final OutboxWriter outboxWriter;
    private final AccessTokenService tokens;
    private final InventoryProperties properties;
    private final InventoryMetrics metrics;
    private final SoldOutPublisher soldOutPublisher;

    public InventoryService(
            InventoryRepository repository,
            OutboxWriter outboxWriter,
            AccessTokenService tokens,
            InventoryProperties properties,
            InventoryMetrics metrics,
            SoldOutPublisher soldOutPublisher
    ) {
        this.repository = repository;
        this.outboxWriter = outboxWriter;
        this.tokens = tokens;
        this.properties = properties;
        this.metrics = metrics;
        this.soldOutPublisher = soldOutPublisher;
    }

    @Transactional
    public EvalSetupResponse seed(String storeId, String productId, int stock, int userCount) {
        repository.upsertStore(storeId, storeId, 12.9716, 77.5946);
        StockItem locked = repository.lockStock(storeId, productId).orElse(null);
        if (locked == null) {
            repository.insertStockIfAbsent(storeId, productId, stock);
            locked = repository.lockStock(storeId, productId)
                    .orElseThrow(() -> ApiException.notFound("Stock row missing after insert"));
        }

        List<Reservation> open = repository.lockOpenReservations(storeId, productId);
        for (Reservation reservation : open) {
            repository.markReleased(reservation.id(), ReleaseReasons.EVAL_RESET)
                    .orElseThrow(() -> ApiException.conflict("Reservation changed during eval reset"));
        }

        StockItem reset = repository.resetStock(storeId, productId, stock);
        String partitionKey = partitionKey(storeId, productId);
        outboxWriter.write(
                EventTypes.STOCK_ADJUSTED,
                "stock_item",
                partitionKey,
                reset.version(),
                partitionKey,
                stockPayload(reset, "SEEDED")
        );
        for (Reservation reservation : open) {
            outboxWriter.write(
                    EventTypes.RESERVATION_RELEASED,
                    "reservation",
                    reservation.id().toString(),
                    reset.version(),
                    partitionKey,
                    releasedPayload(reservation, reset, ReleaseReasons.EVAL_RESET)
            );
        }

        List<EvalSetupResponse.EvalUser> users = new ArrayList<>(userCount);
        for (int i = 0; i < userCount; i++) {
            String userId = UUID.randomUUID().toString();
            users.add(new EvalSetupResponse.EvalUser(userId, tokens.issue(userId)));
        }
        return new EvalSetupResponse(users);
    }

    @Transactional
    public ReserveResponse reserve(String userId, String storeId, String productId, int qty) {
        try {
            return reserveInTx(userId, storeId, productId, qty);
        } catch (ApiException ex) {
            if (ex.code() == com.blinkut.contracts.api.ErrorCode.SOLD_OUT) {
                soldOutPublisher.publish(userId, storeId, productId);
            }
            throw ex;
        }
    }

    private ReserveResponse reserveInTx(String userId, String storeId, String productId, int qty) {
        StockItem updated = repository.tryReserve(storeId, productId, qty).orElse(null);
        if (updated == null) {
            if (repository.findStock(storeId, productId).isEmpty()) {
                throw ApiException.notFound("Store does not sell this product");
            }
            metrics.reserveSoldOut();
            throw ApiException.soldOut();
        }

        UUID reservationId = UUID.randomUUID();
        Reservation reservation = repository.insertReservation(
                reservationId,
                storeId,
                productId,
                userId,
                qty,
                properties.reservationTtlSeconds()
        );
        String partitionKey = partitionKey(storeId, productId);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reservationId", reservation.id().toString());
        payload.put("storeId", storeId);
        payload.put("productId", productId);
        payload.put("userId", userId);
        payload.put("qty", qty);
        payload.put("available", updated.available());
        payload.put("reserved", updated.reserved());
        payload.put("expiresAt", reservation.expiresAt().toString());
        payload.put("version", updated.version());
        outboxWriter.write(
                EventTypes.RESERVATION_CREATED,
                "reservation",
                reservation.id().toString(),
                updated.version(),
                partitionKey,
                payload
        );
        metrics.reserveSucceeded();
        return new ReserveResponse(reservation.id().toString(), reservation.expiresAt());
    }

    @Transactional(readOnly = true)
    public NearestStoresResponse nearestStores(String productId, double lat, double lng) {
        List<NearestStoresResponse.StoreOffer> offers = repository.storesSelling(productId).stream()
                .map(store -> new RankedStore(store, Geo.distanceKm(lat, lng, store.lat(), store.lng())))
                .sorted(Comparator.comparingDouble(RankedStore::distanceKm))
                .map(ranked -> new NearestStoresResponse.StoreOffer(
                        ranked.store().storeId(),
                        ranked.store().name(),
                        ranked.store().available(),
                        roundKm(ranked.distanceKm())
                ))
                .toList();
        return new NearestStoresResponse(productId, offers);
    }

    @Transactional
    public ReserveNearestResponse reserveNearest(String userId, String productId, int qty, double lat, double lng) {
        List<RankedStore> ranked = repository.storesSelling(productId).stream()
                .filter(store -> store.available() >= qty)
                .map(store -> new RankedStore(store, Geo.distanceKm(lat, lng, store.lat(), store.lng())))
                .sorted(Comparator.comparingDouble(RankedStore::distanceKm))
                .toList();
        if (ranked.isEmpty()) {
            if (repository.storesSelling(productId).isEmpty()) {
                throw ApiException.notFound("No store sells this product");
            }
            metrics.reserveSoldOut();
            soldOutPublisher.publish(userId, repository.storesSelling(productId).get(0).storeId(), productId);
            throw ApiException.soldOut();
        }
        ApiException lastSoldOut = null;
        for (RankedStore candidate : ranked) {
            try {
                ReserveResponse reserved = reserveInTx(userId, candidate.store().storeId(), productId, qty);
                return new ReserveNearestResponse(
                        reserved.reservationId(),
                        reserved.expiresAt(),
                        candidate.store().storeId(),
                        roundKm(candidate.distanceKm())
                );
            } catch (ApiException ex) {
                if (ex.code() == com.blinkut.contracts.api.ErrorCode.SOLD_OUT) {
                    lastSoldOut = ex;
                    continue;
                }
                throw ex;
            }
        }
        soldOutPublisher.publish(userId, ranked.get(ranked.size() - 1).store().storeId(), productId);
        throw lastSoldOut == null ? ApiException.soldOut() : lastSoldOut;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> restockSuggestions(int windowMinutes) {
        int window = Math.max(windowMinutes, 1);
        List<Map<String, Object>> suggestions = new ArrayList<>();
        for (InventoryRepository.RestockRow row : repository.restockRows(window)) {
            double velocityPerHour = row.sold() * (60.0 / window);
            int coverHours = 2;
            int target = (int) Math.ceil(velocityPerHour * coverHours);
            int suggest = Math.max(target - row.available(), 0);
            if (suggest == 0 && row.available() > 0) {
                continue;
            }
            if (row.sold() == 0 && row.available() > 0) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("store_id", row.storeId());
            item.put("product_id", row.productId());
            item.put("available", row.available());
            item.put("on_hand", row.onHand());
            item.put("sold_in_window", row.sold());
            item.put("window_minutes", window);
            item.put("velocity_per_hour", Math.round(velocityPerHour * 100.0) / 100.0);
            item.put("suggested_restock", Math.max(suggest, row.available() == 0 ? 10 : 0));
            suggestions.add(item);
        }
        return suggestions;
    }

    private static double roundKm(double km) {
        return Math.round(km * 100.0) / 100.0;
    }

    private record RankedStore(StoreStock store, double distanceKm) {
    }

    @Transactional(readOnly = true)
    public ReservationView get(UUID reservationId) {
        return toView(requireReservation(reservationId));
    }

    @Transactional
    public ReservationView hold(UUID reservationId, String userId, String orderId) {
        Reservation current = requireReservation(reservationId);
        repository.lockStock(current.storeId(), current.productId())
                .orElseThrow(() -> ApiException.notFound("Stock row missing"));
        Reservation locked = repository.lockReservation(reservationId)
                .orElseThrow(() -> ApiException.notFound("Reservation not found"));

        if (!locked.userId().equals(userId)) {
            throw ApiException.reservationUnavailable("Reservation belongs to another user");
        }
        if (locked.status() == ReservationStatus.HELD && orderId.equals(locked.orderId())) {
            if (repository.isExpired(reservationId)) {
                throw ApiException.reservationUnavailable("Reservation expired");
            }
            return toView(locked);
        }
        if (locked.status() != ReservationStatus.ACTIVE) {
            throw ApiException.reservationUnavailable("Reservation is not active");
        }
        if (repository.isExpired(reservationId)) {
            throw ApiException.reservationUnavailable("Reservation expired");
        }

        Reservation held;
        try {
            held = repository.markHeld(reservationId, orderId, properties.reservationHoldSeconds())
                    .orElseThrow(() -> ApiException.reservationUnavailable("Reservation could not be held"));
        } catch (DuplicateKeyException ex) {
            throw ApiException.conflict("Order already bound to another reservation");
        }
        StockItem stock = repository.findStock(held.storeId(), held.productId())
                .orElseThrow(() -> ApiException.notFound("Stock row missing"));
        String partitionKey = partitionKey(held.storeId(), held.productId());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reservationId", held.id().toString());
        payload.put("orderId", orderId);
        payload.put("storeId", held.storeId());
        payload.put("productId", held.productId());
        payload.put("qty", held.qty());
        payload.put("version", stock.version());
        outboxWriter.write(
                EventTypes.RESERVATION_HELD,
                "reservation",
                held.id().toString(),
                stock.version(),
                partitionKey,
                payload
        );
        return toView(held);
    }

    @Transactional
    public ReservationView confirm(UUID reservationId) {
        Reservation current = requireReservation(reservationId);
        repository.lockStock(current.storeId(), current.productId())
                .orElseThrow(() -> ApiException.notFound("Stock row missing"));
        Reservation locked = repository.lockReservation(reservationId)
                .orElseThrow(() -> ApiException.notFound("Reservation not found"));

        if (locked.status() == ReservationStatus.CONFIRMED) {
            return toView(locked);
        }
        if (locked.status() != ReservationStatus.HELD) {
            throw ApiException.reservationUnavailable("Reservation is not held");
        }
        if (repository.isExpired(reservationId)) {
            throw ApiException.reservationUnavailable("Reservation expired");
        }

        Reservation confirmed = repository.markConfirmed(reservationId)
                .orElseThrow(() -> ApiException.reservationUnavailable("Reservation could not be confirmed"));
        StockItem stock = repository.confirmStock(confirmed.storeId(), confirmed.productId(), confirmed.qty());
        String partitionKey = partitionKey(confirmed.storeId(), confirmed.productId());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reservationId", confirmed.id().toString());
        payload.put("orderId", confirmed.orderId());
        payload.put("storeId", confirmed.storeId());
        payload.put("productId", confirmed.productId());
        payload.put("qty", confirmed.qty());
        payload.put("available", stock.available());
        payload.put("reserved", stock.reserved());
        payload.put("version", stock.version());
        outboxWriter.write(
                EventTypes.RESERVATION_CONFIRMED,
                "reservation",
                confirmed.id().toString(),
                stock.version(),
                partitionKey,
                payload
        );
        return toView(confirmed);
    }

    @Transactional
    public ReservationView release(UUID reservationId, String reason) {
        if (!ReleaseReasons.isKnown(reason) || ReleaseReasons.EVAL_RESET.equals(reason)) {
            throw ApiException.validation("Unknown release reason");
        }
        return releaseInternal(reservationId, reason, false);
    }

    @Transactional
    public void expireIfNeeded(UUID reservationId) {
        Reservation current = repository.findReservation(reservationId).orElse(null);
        if (current == null || !current.isOpen()) {
            return;
        }
        repository.lockStock(current.storeId(), current.productId())
                .orElseThrow(() -> ApiException.notFound("Stock row missing"));
        Reservation locked = repository.lockReservation(reservationId).orElse(null);
        if (locked == null || !locked.isOpen() || !repository.isExpired(reservationId)) {
            return;
        }
        String reason = locked.status() == ReservationStatus.HELD
                ? ReleaseReasons.PAYMENT_TIMEOUT
                : ReleaseReasons.TTL_EXPIRED;
        releaseLocked(locked, reason);
    }

    private ReservationView releaseInternal(UUID reservationId, String reason, boolean allowEvalReset) {
        Reservation current = requireReservation(reservationId);
        repository.lockStock(current.storeId(), current.productId())
                .orElseThrow(() -> ApiException.notFound("Stock row missing"));
        Reservation locked = repository.lockReservation(reservationId)
                .orElseThrow(() -> ApiException.notFound("Reservation not found"));

        if (locked.status() == ReservationStatus.RELEASED) {
            return toView(locked);
        }
        if (locked.status() == ReservationStatus.CONFIRMED) {
            return toView(locked);
        }
        if (!allowEvalReset && !locked.isOpen()) {
            throw ApiException.reservationUnavailable("Reservation cannot be released");
        }
        return toView(releaseLocked(locked, reason));
    }

    private Reservation releaseLocked(Reservation locked, String reason) {
        Reservation released = repository.markReleased(locked.id(), reason)
                .orElseThrow(() -> ApiException.reservationUnavailable("Reservation could not be released"));
        StockItem stock = repository.releaseStock(released.storeId(), released.productId(), released.qty());
        String partitionKey = partitionKey(released.storeId(), released.productId());
        outboxWriter.write(
                EventTypes.RESERVATION_RELEASED,
                "reservation",
                released.id().toString(),
                stock.version(),
                partitionKey,
                releasedPayload(released, stock, reason)
        );
        return released;
    }

    private Reservation requireReservation(UUID reservationId) {
        return repository.findReservation(reservationId)
                .orElseThrow(() -> ApiException.notFound("Reservation not found"));
    }

    private static ReservationView toView(Reservation reservation) {
        return new ReservationView(
                reservation.id().toString(),
                reservation.storeId(),
                reservation.productId(),
                reservation.userId(),
                reservation.qty(),
                reservation.status().name(),
                reservation.orderId(),
                reservation.expiresAt()
        );
    }

    private static String partitionKey(String storeId, String productId) {
        return storeId + ":" + productId;
    }

    private static Map<String, Object> stockPayload(StockItem stock, String reason) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("storeId", stock.storeId());
        payload.put("productId", stock.productId());
        payload.put("available", stock.available());
        payload.put("reserved", stock.reserved());
        payload.put("onHand", stock.onHand());
        payload.put("version", stock.version());
        payload.put("reason", reason);
        return payload;
    }

    private static Map<String, Object> releasedPayload(Reservation reservation, StockItem stock, String reason) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reservationId", reservation.id().toString());
        payload.put("userId", reservation.userId());
        if (reservation.orderId() != null) {
            payload.put("orderId", reservation.orderId());
        }
        payload.put("storeId", reservation.storeId());
        payload.put("productId", reservation.productId());
        payload.put("qty", reservation.qty());
        payload.put("available", stock.available());
        payload.put("reserved", stock.reserved());
        payload.put("reason", reason);
        payload.put("version", stock.version());
        return payload;
    }
}
