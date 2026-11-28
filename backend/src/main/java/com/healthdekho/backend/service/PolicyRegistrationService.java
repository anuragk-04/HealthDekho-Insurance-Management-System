
package com.healthdekho.backend.service;

import com.healthdekho.backend.dto.PolicyRegistrationRequest;
import com.healthdekho.backend.dto.PolicyRegistrationResponse;
import com.healthdekho.backend.entity.Customer;
import com.healthdekho.backend.entity.CustomerPolicy;
import com.healthdekho.backend.entity.InsuranceProduct;
import com.healthdekho.backend.entity.PremiumInstallment;
import com.healthdekho.backend.repository.CustomerPolicyRepository;
import com.healthdekho.backend.repository.CustomerRepository;
import com.healthdekho.backend.repository.InsuranceProductRepository;
import com.healthdekho.backend.repository.PremiumInstallmentRepository;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Service
public class PolicyRegistrationService {

    private final CustomerRepository customerRepository;
    private final InsuranceProductRepository productRepository;
    private final CustomerPolicyRepository policyRepository;
    private final PremiumInstallmentRepository installmentRepository;
    private final PolicyNumberGenerator policyNumberGenerator;

    public PolicyRegistrationService(
            CustomerRepository customerRepository,
            InsuranceProductRepository productRepository,
            CustomerPolicyRepository policyRepository,
            PremiumInstallmentRepository installmentRepository,
            PolicyNumberGenerator policyNumberGenerator
    ) {
        this.customerRepository = customerRepository;
        this.productRepository = productRepository;
        this.policyRepository = policyRepository;
        this.installmentRepository = installmentRepository;
        this.policyNumberGenerator = policyNumberGenerator;
    }

    @Transactional
    public PolicyRegistrationResponse registerPolicy(
            PolicyRegistrationRequest request
    ) {

        if (request == null || request.productId() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Product ID is required");
        }

        // 1. Identify the logged-in customer
        String email = SecurityContextHolder.getContext()
                .getAuthentication()
                .getName();

        Customer customer = customerRepository.findByEmail(email)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Customer not found"));

        // 2. Find the selected insurance product
        InsuranceProduct product = productRepository.findById(request.productId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Insurance product not found"));

        // 3. Check whether the product is active
        if (!Boolean.TRUE.equals(product.getActive())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Insurance product is inactive");
        }

        // 4. Check customer age eligibility
        LocalDate today = LocalDate.now();

        int age = Period.between(
                customer.getDateOfBirth(), today
        ).getYears();

        if ((product.getMinAge() != null && age < product.getMinAge())
                || (product.getMaxAge() != null && age > product.getMaxAge())) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Customer is not eligible for this product based on age");
        }

        // 5. Use the fixed term defined by the insurance product
        Integer configuredTerm = product.getPolicyTermYears();

        if (configuredTerm == null || configuredTerm <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Insurance product has an invalid policy term");
        }

        int termYears = configuredTerm;

        // 6. Prevent duplicate product registration
        if (policyRepository.existsByCustomer_IdAndInsuranceProduct_Id(
                customer.getId(), product.getId())) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Customer has already registered for this product");
        }

        // 7. Calculate premium installments
        int monthsBetweenInstallments =
                getMonthsBetweenInstallments(product.getPremiumFrequency());

        int installmentsPerYear = 12 / monthsBetweenInstallments;
        int totalInstallments = termYears * installmentsPerYear;

        BigDecimal premiumAmount = product.getPremiumAmount();

        BigDecimal totalPremium = premiumAmount.multiply(
                BigDecimal.valueOf(totalInstallments));

        LocalDate maturityDate = today.plusYears(termYears);

        // 8. Create customer policy
        CustomerPolicy policy = new CustomerPolicy();

        policy.setPolicyNumber(
                policyNumberGenerator.generatePolicyNumber());

        policy.setCustomer(customer);
        policy.setInsuranceProduct(product);
        policy.setStartDate(today);
        policy.setMaturityDate(maturityDate);
        policy.setTermYears(termYears);
        policy.setPremiumAmount(premiumAmount);
        policy.setPremiumFrequency(product.getPremiumFrequency());
        policy.setSumInsured(product.getSumInsured());
        policy.setTotalPremium(totalPremium);
        policy.setStatus("ACTIVE");

        CustomerPolicy savedPolicy = policyRepository.save(policy);

        // 9. Generate premium installments
        List<PremiumInstallment> installments = new ArrayList<>();

        for (int i = 0; i < totalInstallments; i++) {

            LocalDate dueDate = today.plusMonths(
                    (long) i * monthsBetweenInstallments);

            PremiumInstallment installment = new PremiumInstallment();

            installment.setCustomerPolicy(savedPolicy);
            installment.setInstallmentNumber(i + 1);
            installment.setDueDate(dueDate);

            // Matches the grace-period rule in data 1.sql
            installment.setGracePeriodEndDate(
                    dueDate.plusMonths(1));

            installment.setAmount(premiumAmount);
            installment.setPenaltyAmount(BigDecimal.ZERO);
            installment.setAmountPaid(BigDecimal.ZERO);
            installment.setStatus("PENDING");

            installments.add(installment);
        }

        installmentRepository.saveAll(installments);

        // 10. Return policy registration details
        return new PolicyRegistrationResponse(
                savedPolicy.getId(),
                savedPolicy.getPolicyNumber(),
                product.getProductName(),
                savedPolicy.getStartDate(),
                savedPolicy.getMaturityDate(),
                savedPolicy.getTermYears(),
                savedPolicy.getPremiumAmount(),
                savedPolicy.getPremiumFrequency(),
                savedPolicy.getSumInsured(),
                savedPolicy.getTotalPremium(),
                savedPolicy.getStatus(),
                totalInstallments
        );
    }

    private int getMonthsBetweenInstallments(String frequency) {

        if (frequency == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Premium frequency is missing");
        }

        return switch (frequency.toUpperCase(Locale.ROOT)) {
            case "MONTHLY" -> 1;
            case "QUARTERLY" -> 3;
            case "HALF_YEARLY", "HALF-YEARLY" -> 6;
            case "YEARLY", "ANNUALLY" -> 12;
            default -> throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unsupported premium frequency: " + frequency);
        };
    }
}
