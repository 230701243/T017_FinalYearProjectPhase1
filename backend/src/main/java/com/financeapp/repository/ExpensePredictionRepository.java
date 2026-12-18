package com.financeapp.repository;

import com.financeapp.model.ExpensePrediction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ExpensePredictionRepository extends JpaRepository<ExpensePrediction, Long> {
    List<ExpensePrediction> findByUsernameOrderByCreatedAtDesc(String username);
}
