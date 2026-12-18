package com.financeapp.repository;

import com.financeapp.model.DismissedRecurringPattern;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface DismissedRecurringPatternRepository extends JpaRepository<DismissedRecurringPattern, Long> {
    List<DismissedRecurringPattern> findByUsername(String username);
    Optional<DismissedRecurringPattern> findByUsernameAndNormalizedMerchant(String username, String normalizedMerchant);
}
