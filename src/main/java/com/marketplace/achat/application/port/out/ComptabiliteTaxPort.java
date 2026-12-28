package com.marketplace.achat.application.port.out;

import com.marketplace.achat.domain.order.AddressSnapshot;
import com.marketplace.achat.domain.shared.Money;
import com.marketplace.achat.domain.shared.ProductId;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import java.util.Map;

/**
 * Output port for the Comptabilite bounded context (upstream tax policy & TVA calculation owner).
 */
public interface ComptabiliteTaxPort {

    record TaxableLineInput(
            ProductId productId,
            String taxCategory,
            Money taxableBase
    ) {}

    record TaxCalculationRequest(
            AddressSnapshot destinationAddress,
            Currency currency,
            List<TaxableLineInput> lines
    ) {}

    record CalculatedLineTax(
            ProductId productId,
            BigDecimal taxRate,
            Money taxAmount
    ) {}

    record TaxCalculationResult(
            String calculationRef,
            String roundingPolicy,
            Map<ProductId, CalculatedLineTax> lineTaxes
    ) {}

    TaxCalculationResult calculateTaxes(TaxCalculationRequest request);
}
