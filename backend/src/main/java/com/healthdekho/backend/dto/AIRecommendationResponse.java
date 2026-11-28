
package com.healthdekho.backend.dto;

import java.time.LocalDateTime;
import java.util.List;

public record AIRecommendationResponse(

        LocalDateTime createdAt,

        List<RecommendedProduct> recommendations

) {

    public record RecommendedProduct(

            Long recommendationId,

            Long productId,

            String productCode,

            String productName,

            String insuranceType,

            String rationale,

            String suitability

    ) {}

}
