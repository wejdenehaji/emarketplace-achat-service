package com.marketplace.achat.adapter.in.web.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record SubmitCheckoutRequest(
        @NotNull(message = "cartId is required")
        UUID cartId,

        @NotNull(message = "buyer contact snapshot is required")
        @Valid
        BuyerInput buyer,

        @NotNull(message = "deliveryAddress is required")
        @Valid
        AddressInput deliveryAddress,

        @NotBlank(message = "paymentMethodToken is required (tokenized reference from Paiement, never raw card numbers)")
        @Size(max = 128, message = "paymentMethodToken must not exceed 128 characters")
        String paymentMethodToken,

        @Size(max = 64, message = "promotionCode must not exceed 64 characters")
        String promotionCode
) {
    public record BuyerInput(
            @NotBlank(message = "buyer.fullName is required")
            @Size(max = 200)
            String fullName,

            @NotBlank(message = "buyer.email is required")
            @Email(message = "buyer.email must be a valid email address")
            @Size(max = 254)
            String email,

            @NotBlank(message = "buyer.phone is required")
            @Size(max = 40)
            String phone
    ) {}

    public record AddressInput(
            @NotBlank(message = "deliveryAddress.street is required")
            @Size(max = 255)
            String street,

            @NotBlank(message = "deliveryAddress.city is required")
            @Size(max = 120)
            String city,

            @NotBlank(message = "deliveryAddress.postalCode is required")
            @Size(max = 32)
            String postalCode,

            @NotBlank(message = "deliveryAddress.country is required")
            @Size(max = 64)
            String country
    ) {}
}
