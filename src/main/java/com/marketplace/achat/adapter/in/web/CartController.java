package com.marketplace.achat.adapter.in.web;

import com.marketplace.achat.adapter.in.web.dto.AddCartItemRequest;
import com.marketplace.achat.adapter.in.web.dto.CartResponse;
import com.marketplace.achat.adapter.in.web.dto.UpdateCartItemQuantityRequest;
import com.marketplace.achat.application.dto.CartView;
import com.marketplace.achat.application.port.in.ManageCartUseCase;
import com.marketplace.achat.configuration.BuyerSecurityContextResolver;
import com.marketplace.achat.domain.cart.CartId;
import com.marketplace.achat.domain.cart.CartItemId;
import com.marketplace.achat.domain.shared.ProductId;
import com.marketplace.achat.domain.shared.Quantity;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/carts")
@Tag(name = "Carts", description = "Shopping cart lifecycle for guests and registered customers")
public class CartController {

    private final ManageCartUseCase manageCartUseCase;
    private final BuyerSecurityContextResolver securityResolver;

    public CartController(ManageCartUseCase manageCartUseCase, BuyerSecurityContextResolver securityResolver) {
        this.manageCartUseCase = manageCartUseCase;
        this.securityResolver = securityResolver;
    }

    @PostMapping
    @Operation(summary = "Create a cart for the authenticated registered customer or a guest session")
    public ResponseEntity<CartResponse> createCart() {
        CartView created = manageCartUseCase.createCart(securityResolver.resolveCurrentBuyer());
        return ResponseEntity
                .created(URI.create("/api/v1/carts/" + created.cartId()))
                .body(CartResponse.from(created));
    }

    @GetMapping("/{cartId}")
    @Operation(summary = "Retrieve a cart with indicative pricing from Vente")
    public ResponseEntity<CartResponse> getCart(@PathVariable UUID cartId) {
        CartView view = manageCartUseCase.getCart(CartId.of(cartId), securityResolver.resolveCurrentBuyer());
        return ResponseEntity.ok(CartResponse.from(view));
    }

    @PostMapping("/{cartId}/items")
    @Operation(summary = "Add a purchasable product and positive quantity to a cart")
    public ResponseEntity<CartResponse> addItem(
            @PathVariable UUID cartId,
            @Valid @RequestBody AddCartItemRequest request
    ) {
        CartView updated = manageCartUseCase.addItem(
                CartId.of(cartId),
                ProductId.of(request.productId()),
                Quantity.of(request.quantity()),
                securityResolver.resolveCurrentBuyer()
        );
        return ResponseEntity.ok(CartResponse.from(updated));
    }

    @PatchMapping("/{cartId}/items/{itemId}")
    @Operation(summary = "Update the positive quantity of an existing cart item")
    public ResponseEntity<CartResponse> updateItemQuantity(
            @PathVariable UUID cartId,
            @PathVariable UUID itemId,
            @Valid @RequestBody UpdateCartItemQuantityRequest request
    ) {
        CartView updated = manageCartUseCase.updateItemQuantity(
                CartId.of(cartId),
                CartItemId.of(itemId),
                Quantity.of(request.quantity()),
                securityResolver.resolveCurrentBuyer()
        );
        return ResponseEntity.ok(CartResponse.from(updated));
    }

    @DeleteMapping("/{cartId}/items/{itemId}")
    @Operation(summary = "Remove an item from a cart")
    public ResponseEntity<Void> removeItem(
            @PathVariable UUID cartId,
            @PathVariable UUID itemId
    ) {
        manageCartUseCase.removeItem(CartId.of(cartId), CartItemId.of(itemId), securityResolver.resolveCurrentBuyer());
        return ResponseEntity.noContent().build();
    }
}
