package com.blinkut.catalog.api;

import com.blinkut.catalog.service.CatalogQueryService;
import com.blinkut.contracts.api.StoreProductsResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Catalog")
public class StoreProductsController {

    private final CatalogQueryService catalogQueryService;

    public StoreProductsController(CatalogQueryService catalogQueryService) {
        this.catalogQueryService = catalogQueryService;
    }

    @GetMapping("/api/stores/{storeId}/products")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "List products for a store from the cached read model")
    public StoreProductsResponse list(@PathVariable("storeId") String storeId) {
        return catalogQueryService.getStoreProducts(storeId);
    }
}
