package com.financeapp.repository;

import com.financeapp.model.MerchantCategoryMapping;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface MerchantCategoryMappingRepository extends JpaRepository<MerchantCategoryMapping, Long> {
    List<MerchantCategoryMapping> findByUsernameOrderByLastUsedAtDesc(String username);
    Optional<MerchantCategoryMapping> findByUsernameAndNormalizedMerchantAndTransactionType(
            String username,
            String normalizedMerchant,
            String transactionType
    );
}
