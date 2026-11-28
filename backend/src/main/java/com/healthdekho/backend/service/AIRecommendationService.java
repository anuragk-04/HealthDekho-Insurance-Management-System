
package com.healthdekho.backend.service;

import com.healthdekho.backend.ai.AIProductCandidate;
import com.healthdekho.backend.ai.AIRecommendationResult;
import com.healthdekho.backend.ai.BedrockRecommendationService;
import com.healthdekho.backend.dto.AIRecommendationRequestDto;
import com.healthdekho.backend.dto.AIRecommendationResponse;
import com.healthdekho.backend.entity.Customer;
import com.healthdekho.backend.entity.CustomerPolicy;
import com.healthdekho.backend.entity.InsuranceProduct;
import com.healthdekho.backend.entity.PolicyRecommendation;
import com.healthdekho.backend.repository.CustomerPolicyRepository;
import com.healthdekho.backend.repository.CustomerRepository;
import com.healthdekho.backend.repository.InsuranceProductRepository;
import com.healthdekho.backend.repository.PolicyRecommendationRepository;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Period;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY;

@Service
public class AIRecommendationService {

    private final CustomerRepository customerRepository;
    private final CustomerPolicyRepository customerPolicyRepository;
    private final InsuranceProductRepository insuranceProductRepository;
    private final PolicyRecommendationRepository recommendationRepository;
    private final BedrockRecommendationService bedrockRecommendationService;

    public AIRecommendationService(
            CustomerRepository customerRepository,
            CustomerPolicyRepository customerPolicyRepository,
            InsuranceProductRepository insuranceProductRepository,
            PolicyRecommendationRepository recommendationRepository,
            BedrockRecommendationService bedrockRecommendationService
    ) {
        this.customerRepository = customerRepository;
        this.customerPolicyRepository = customerPolicyRepository;
        this.insuranceProductRepository = insuranceProductRepository;
        this.recommendationRepository = recommendationRepository;
        this.bedrockRecommendationService = bedrockRecommendationService;
    }

    // Main FR-2 recommendation workflow
    @Transactional
    public AIRecommendationResponse generateRecommendations(
            AIRecommendationRequestDto request
    ) {

        // 1. Identify the logged-in customer
        String email = SecurityContextHolder.getContext()
                .getAuthentication()
                .getName();

        Customer customer = customerRepository.findByEmail(email)
                .orElseThrow(() -> new ResponseStatusException(
                        NOT_FOUND, "Customer not found"
                ));

        // 2. Validate input
        validateRequest(request);

        // Use the date of birth stored in PostgreSQL
        // instead of trusting the date supplied by the frontend
        int age = Period.between(
                customer.getDateOfBirth(),
                LocalDate.now()
        ).getYears();

        // 3. Find eligible products
        List<AIProductCandidate> candidates =
                buildEligibleCandidates(customer, request, age);

        // 4. Ask Amazon Bedrock for recommendations
        AIRecommendationResult aiResult =
                bedrockRecommendationService.generateRecommendations(
                        request,
                        age,
                        candidates
                );

        // 5. Validate AI output
        List<AIRecommendationResult.RecommendedProduct> validatedResults =
                validateAIResults(aiResult, candidates);

        // No recommendation rows are saved if AI returns an empty list
        if (validatedResults.isEmpty()) {
            return new AIRecommendationResponse(
                    LocalDateTime.now(),
                    List.of()
            );
        }

        // 6. Save one database row per recommended product
        List<AIRecommendationResponse.RecommendedProduct> responseItems =
                saveRecommendations(
                        customer,
                        request,
                        age,
                        validatedResults
                );

        // 7. Return the response
        return new AIRecommendationResponse(
                LocalDateTime.now(),
                responseItems
        );
    }

    // Validate customer input
    private void validateRequest(AIRecommendationRequestDto request) {

        if (request == null) {
            throw new ResponseStatusException(
                    BAD_REQUEST, "Recommendation request is required"
            );
        }

        if (request.preferredTermYears() == null ||
                request.preferredTermYears() <= 0) {

            throw new ResponseStatusException(
                    BAD_REQUEST, "Preferred term must be positive"
            );
        }

        if (request.goalsAndPreferences() == null ||
                request.goalsAndPreferences().isBlank()) {

            throw new ResponseStatusException(
                    BAD_REQUEST, "Goals and preferences are required"
            );
        }
    }

    // Fetch eligible products for the logged-in customer
    @Transactional(readOnly = true)
    public List<AIProductCandidate> getEligibleCandidates(
            AIRecommendationRequestDto request
    ) {

        validateRequest(request);

        String email = SecurityContextHolder.getContext()
                .getAuthentication()
                .getName();

        Customer customer = customerRepository.findByEmail(email)
                .orElseThrow(() -> new ResponseStatusException(
                        NOT_FOUND, "Customer not found"
                ));

        int age = Period.between(
                customer.getDateOfBirth(),
                LocalDate.now()
        ).getYears();

        return buildEligibleCandidates(customer, request, age);
    }

    // Build the list of products that satisfy the eligibility rules
    private List<AIProductCandidate> buildEligibleCandidates(
            Customer customer,
            AIRecommendationRequestDto request,
            int age
    ) {

        // Find products already registered by this customer
        List<CustomerPolicy> registeredPolicies =
                customerPolicyRepository
                        .findByCustomer_IdOrderByStartDateDesc(customer.getId());

        Set<Long> registeredProductIds = registeredPolicies.stream()
                .map(policy -> policy.getInsuranceProduct().getId())
                .collect(Collectors.toSet());

        // Filter active products
        List<AIProductCandidate> candidates =
                insuranceProductRepository.findByActiveTrue()
                        .stream()

                        // Exclude products the customer already owns
                        .filter(product ->
                                !registeredProductIds.contains(product.getId()))

                        // Check minimum and maximum entry age
                        .filter(product ->
                                (product.getMinAge() == null
                                        || age >= product.getMinAge())
                                &&
                                (product.getMaxAge() == null
                                        || age <= product.getMaxAge()))

                        // The product has one fixed policy term
                        .filter(product ->
                                product.getPolicyTermYears() != null
                                &&
                                product.getPolicyTermYears().equals(
                                        request.preferredTermYears()
                                ))

                        // Apply optional insurance type preference
                        .filter(product ->
                                request.preferredInsuranceType() == null
                                || request.preferredInsuranceType().isBlank()
                                || product.getInsuranceType().equalsIgnoreCase(
                                        request.preferredInsuranceType()
                                ))

                        // Build the AI candidate using actual database values
                        .map(product -> new AIProductCandidate(
                                product.getId(),
                                product.getProductCode(),
                                product.getProductName(),
                                product.getInsuranceType(),
                                product.getMinAge(),
                                product.getMaxAge(),
                                product.getPolicyTermYears(),
                                product.getPremiumAmount(),
                                product.getPremiumFrequency(),
                                product.getSumInsured()
                        ))
                        .toList();

        if (candidates.isEmpty()) {
            throw new ResponseStatusException(
                    UNPROCESSABLE_ENTITY,
                    "No eligible insurance products found"
            );
        }

        return candidates;
    }

    // Validate that AI recommends only eligible products
    private List<AIRecommendationResult.RecommendedProduct> validateAIResults(
            AIRecommendationResult aiResult,
            List<AIProductCandidate> candidates
    ) {

        if (aiResult == null || aiResult.recommendations() == null) {
            throw new IllegalStateException(
                    "AI returned an invalid recommendation response"
            );
        }

        Set<Long> eligibleProductIds = new HashSet<>();

        for (AIProductCandidate candidate : candidates) {
            eligibleProductIds.add(candidate.productId());
        }

        Set<Long> processedProductIds = new HashSet<>();

        List<AIRecommendationResult.RecommendedProduct> validated =
                new ArrayList<>();

        for (AIRecommendationResult.RecommendedProduct item :
                aiResult.recommendations()) {

            if (item == null ||
                    item.productId() == null ||
                    !eligibleProductIds.contains(item.productId())) {

                throw new IllegalStateException(
                        "AI returned an unknown or ineligible product ID"
                );
            }

            if (item.rationale() == null ||
                    item.rationale().isBlank() ||
                    item.suitability() == null ||
                    item.suitability().isBlank()) {

                throw new IllegalStateException(
                        "AI returned incomplete recommendation details"
                );
            }

            // Ignore duplicate product recommendations
            if (!processedProductIds.add(item.productId())) {
                continue;
            }

            // Maximum of three recommendations
            if (validated.size() < 3) {
                validated.add(item);
            }
        }

        return validated;
    }

    // Save each recommendation directly into policy_recommendations
    private List<AIRecommendationResponse.RecommendedProduct>
    saveRecommendations(
            Customer customer,
            AIRecommendationRequestDto request,
            int age,
            List<AIRecommendationResult.RecommendedProduct> aiResults
    ) {

        Set<Long> recommendedIds = aiResults.stream()
                .map(AIRecommendationResult.RecommendedProduct::productId)
                .collect(Collectors.toSet());

        // Fetch trusted product entities from the database
        Map<Long, InsuranceProduct> productsById = new HashMap<>();

        for (InsuranceProduct product :
                insuranceProductRepository.findAllById(recommendedIds)) {

            productsById.put(product.getId(), product);
        }

        List<PolicyRecommendation> recommendationsToSave =
                new ArrayList<>();

        for (AIRecommendationResult.RecommendedProduct result : aiResults) {

            InsuranceProduct product = productsById.get(result.productId());

            if (product == null) {
                throw new IllegalStateException(
                        "Recommended product no longer exists"
                );
            }

            PolicyRecommendation recommendation =
                    new PolicyRecommendation();

            recommendation.setCustomer(customer);
            recommendation.setInsuranceProduct(product);
            recommendation.setCustomerGoal(
                    request.goalsAndPreferences()
            );
            recommendation.setCustomerAge(age);
            recommendation.setRecommendationReason(
                    result.rationale()
            );
            recommendation.setSuitabilityDescription(
                    result.suitability()
            );

            recommendationsToSave.add(recommendation);
        }

        // Persist all recommendation rows
        List<PolicyRecommendation> savedRecommendations =
                recommendationRepository.saveAll(recommendationsToSave);

        // Build API response using saved database IDs
        List<AIRecommendationResponse.RecommendedProduct> response =
                new ArrayList<>();

        for (int i = 0; i < savedRecommendations.size(); i++) {

            PolicyRecommendation saved = savedRecommendations.get(i);
            InsuranceProduct product = saved.getInsuranceProduct();

            response.add(
                    new AIRecommendationResponse.RecommendedProduct(
                            saved.getId(),
                            product.getId(),
                            product.getProductCode(),
                            product.getProductName(),
                            product.getInsuranceType(),
                            saved.getRecommendationReason(),
                            saved.getSuitabilityDescription()
                    )
            );
        }

        return response;
    }
}
