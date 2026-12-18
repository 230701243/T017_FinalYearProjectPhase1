package com.financeapp.controller;

import com.financeapp.dto.UserCategoryRuleRequest;
import com.financeapp.model.MerchantCategoryMapping;
import com.financeapp.model.MlModelEvaluation;
import com.financeapp.model.UserCategoryRule;
import com.financeapp.repository.MerchantCategoryMappingRepository;
import com.financeapp.repository.MlModelEvaluationRepository;
import com.financeapp.repository.UserCategoryRuleRepository;
import com.financeapp.service.CategoryService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/categories")
public class CategoryRuleController {

    private final UserCategoryRuleRepository userCategoryRuleRepository;
    private final MerchantCategoryMappingRepository merchantCategoryMappingRepository;
    private final MlModelEvaluationRepository mlModelEvaluationRepository;
    private final CategoryService categoryService;

    public CategoryRuleController(
            UserCategoryRuleRepository userCategoryRuleRepository,
            MerchantCategoryMappingRepository merchantCategoryMappingRepository,
            MlModelEvaluationRepository mlModelEvaluationRepository,
            CategoryService categoryService
    ) {
        this.userCategoryRuleRepository = userCategoryRuleRepository;
        this.merchantCategoryMappingRepository = merchantCategoryMappingRepository;
        this.mlModelEvaluationRepository = mlModelEvaluationRepository;
        this.categoryService = categoryService;
    }

    @GetMapping("/rules")
    public ResponseEntity<List<UserCategoryRule>> getUserRules(Authentication authentication) {
        return ResponseEntity.ok(
                userCategoryRuleRepository.findByUsernameOrderByPriorityAscCreatedAtDesc(authentication.getName())
        );
    }

    @PostMapping("/rules")
    public ResponseEntity<?> createUserRule(
            @Valid @RequestBody UserCategoryRuleRequest request,
            Authentication authentication
    ) {
        if (!CategoryService.isStandardCategory(request.getTargetCategory())
                || "Uncategorized".equalsIgnoreCase(request.getTargetCategory())) {
            return ResponseEntity.badRequest().body(Map.of("message", "Invalid target category."));
        }

        String matchType = request.getMatchType() != null
                ? request.getMatchType().trim().toUpperCase(Locale.ROOT)
                : "CONTAINS";
        if (!List.of("CONTAINS", "EXACT", "REGEX", "MERCHANT").contains(matchType)) {
            return ResponseEntity.badRequest().body(Map.of("message", "Invalid matchType. Use CONTAINS, EXACT, REGEX, or MERCHANT."));
        }

        String txType = request.getTransactionType() != null
                ? request.getTransactionType().trim().toUpperCase(Locale.ROOT)
                : "EXPENSE";
        if (!List.of("EXPENSE", "INCOME", "BOTH").contains(txType)) {
            return ResponseEntity.badRequest().body(Map.of("message", "Invalid transactionType. Use EXPENSE, INCOME, or BOTH."));
        }

        UserCategoryRule rule = new UserCategoryRule();
        rule.setUsername(authentication.getName());
        rule.setRuleName(request.getRuleName().trim());
        rule.setPattern(request.getPattern().trim());
        rule.setMatchType(matchType);
        rule.setTargetCategory(CategoryService.normalizeCategory(request.getTargetCategory()));
        rule.setTransactionType(txType);
        rule.setMinAmount(request.getMinAmount());
        rule.setMaxAmount(request.getMaxAmount());
        rule.setPriority(request.getPriority() != null ? request.getPriority() : 10);
        rule.setActive(true);

        return ResponseEntity.status(HttpStatus.CREATED).body(userCategoryRuleRepository.save(rule));
    }

    @DeleteMapping("/rules/{id}")
    public ResponseEntity<?> deleteUserRule(@PathVariable Long id, Authentication authentication) {
        UserCategoryRule rule = userCategoryRuleRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Rule not found"));
        if (!rule.getUsername().equals(authentication.getName())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Forbidden"));
        }
        userCategoryRuleRepository.delete(rule);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/merchant-mappings")
    public ResponseEntity<List<MerchantCategoryMapping>> getMerchantMappings(Authentication authentication) {
        return ResponseEntity.ok(
                merchantCategoryMappingRepository.findByUsernameOrderByLastUsedAtDesc(authentication.getName())
        );
    }

    @DeleteMapping("/merchant-mappings/{id}")
    public ResponseEntity<?> deleteMerchantMapping(@PathVariable Long id, Authentication authentication) {
        MerchantCategoryMapping mapping = merchantCategoryMappingRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Merchant mapping not found"));
        if (!mapping.getUsername().equals(authentication.getName())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Forbidden"));
        }
        merchantCategoryMappingRepository.delete(mapping);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/evaluate")
    public ResponseEntity<Map<String, Object>> evaluateModels(
            @RequestParam(defaultValue = "EXPENSE") String transactionType,
            Authentication authentication
    ) {
        return ResponseEntity.ok(categoryService.evaluateCategorizationModels(authentication.getName(), transactionType));
    }

    @GetMapping("/evaluations")
    public ResponseEntity<List<MlModelEvaluation>> getSavedEvaluations(Authentication authentication) {
        return ResponseEntity.ok(
                mlModelEvaluationRepository.findByUsernameAndTaskTypeOrderByEvaluatedAtDesc(
                        authentication.getName(), "CATEGORIZATION"
                )
        );
    }
}
