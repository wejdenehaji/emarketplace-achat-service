package com.marketplace.achat.adapter.out.comptabilite;

import com.marketplace.achat.application.port.out.ComptabiliteTaxPort;
import com.marketplace.achat.domain.shared.Money;
import com.marketplace.achat.domain.shared.ProductId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * SIMULATED LOCAL STUB ADAPTER for the external Comptabilite bounded context (TVA/tax authority).
 * Achat never owns tax rules; this stub stands in for the external Comptabilite microservice in local mode.
 */
@Component
@ConditionalOnProperty(name = "achat.integrations.comptabilite.mode", havingValue = "simulated", matchIfMissing = true)
public class SimulatedComptabiliteTaxStubAdapter implements ComptabiliteTaxPort {

    private static final Logger log = LoggerFactory.getLogger(SimulatedComptabiliteTaxStubAdapter.class);

    public SimulatedComptabiliteTaxStubAdapter() {
        log.warn("[SIMULATED-STUB] ComptabiliteTaxPort running in SIMULATED local stub mode (not a live Comptabilite microservice)");
    }

    @Override
    public TaxCalculationResult calculateTaxes(TaxCalculationRequest request) {
        Map<ProductId, CalculatedLineTax> lineTaxes = new LinkedHashMap<>();
        for (TaxableLineInput line : request.lines()) {
            BigDecimal rate = resolveSimulatedRate(line.taxCategory(), request.destinationAddress().country());
            BigDecimal taxValue = line.taxableBase().amount()
                    .multiply(rate)
                    .setScale(2, RoundingMode.HALF_UP);
            lineTaxes.put(
                    line.productId(),
                    new CalculatedLineTax(line.productId(), rate, Money.of(taxValue, request.currency()))
            );
        }
        return new TaxCalculationResult(
                "TAX-SIM-" + UUID.randomUUID().toString().substring(0, 8),
                "HALF_UP_LINE_LEVEL",
                lineTaxes
        );
    }

    private BigDecimal resolveSimulatedRate(String taxCategory, String country) {
        if ("REDUCED_BOOKS".equalsIgnoreCase(taxCategory)) {
            return new BigDecimal("0.0550"); // Simulated 5.5% reduced TVA
        }
        if ("TN".equalsIgnoreCase(country)) {
            return new BigDecimal("0.1900"); // Simulated 19% standard TVA
        }
        return new BigDecimal("0.2000"); // Simulated 20% standard TVA
    }
}
