
package com.healthdekho.backend.ai;

import java.math.BigDecimal;

public record AIProductCandidate(

        Long productId,
        String productCode,
        String productName,
        String insuranceType,

        Integer minAge,
        Integer maxAge,

        Integer policyTermYears,

        BigDecimal premiumAmount,
        String premiumFrequency,
        BigDecimal sumInsured

) {}
