package com.healthdekho.backend.repository;

import com.healthdekho.backend.entity.PolicyRecommendation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PolicyRecommendationRepository
        extends JpaRepository<PolicyRecommendation, Long> {

    List<PolicyRecommendation> findByCustomer_IdOrderByCreatedAtDesc(
            Long customerId
    );
}