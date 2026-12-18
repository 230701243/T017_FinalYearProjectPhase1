package com.financeapp.repository;

import com.financeapp.model.FinancialScenario;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface FinancialScenarioRepository extends JpaRepository<FinancialScenario, Long> {
    List<FinancialScenario> findByUsernameOrderByCreatedAtDesc(String username);
}
