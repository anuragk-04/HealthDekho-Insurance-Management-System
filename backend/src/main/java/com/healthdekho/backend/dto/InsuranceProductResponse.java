
package com.healthdekho.backend.dto;

import java.math.BigDecimal;

public record InsuranceProductResponse(

        Long id,
        String productCode,
        String productName,
        String insuranceType,

        Integer minAge,
        Integer maxAge,

        Integer policyTermYears,

        BigDecimal premiumAmount,
        String premiumFrequency,
        BigDecimal sumInsured

) {
}
