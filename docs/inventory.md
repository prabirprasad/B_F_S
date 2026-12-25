# Inventory

Inventory is the source of truth per store and product.

## Counters

| Column | Meaning |
| --- | --- |
| `on_hand` | Units physically allocated to the flash sale |
| `reserved` | Units held by ACTIVE or HELD reservations |
| `available` | `on_hand - reserved` |

Database checks:

- `available >= 0`
- `reserved >= 0`
- `on_hand >= 0`
- `available + reserved = on_hand`

## Reservation lifecycle

```
ACTIVE --hold--> HELD --confirm--> CONFIRMED
  |               |
  +-- release / TTL --> RELEASED
```

| Transition | Stock effect |
| --- | --- |
| reserve | `available -= qty`, `reserved += qty` |
| hold | no counter change; bind `order_id`; extend lease |
| confirm | `reserved -= qty`, `on_hand -= qty` |
| release | `reserved -= qty`, `available += qty` |

Confirm and release are compare-and-set on status. A second confirm returns the confirmed reservation. A release after confirm is a no-op and leaves counters unchanged. Confirm also requires the hold lease to still be open.

## TTL

`expires_at` is computed with `now()` inside PostgreSQL. The sweeper loads expired ids, then each expiry locks the stock row and then the reservation. Compare-and-set on status means two inventory instances cannot restore the same units twice.

## Eval reset

`POST /api/eval/setup` locks the stock row, marks open reservations `RELEASED` with reason `EVAL_RESET`, then sets `on_hand = available = stock` and `reserved = 0`. Confirm of a reservation released by eval fails. That keeps the hammer test deterministic.
