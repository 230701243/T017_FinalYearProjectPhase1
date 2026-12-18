package com.financeapp.repository;

import com.financeapp.model.FinancialResilienceHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface FinancialResilienceHistoryRepository extends JpaRepository<FinancialResilienceHistory, Long> {
    List<FinancialResilienceHistory> findByUsernameOrderByRecordedAtDesc(String username);
}
