package com.financeapp.repository;

import com.financeapp.model.MlModelEvaluation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface MlModelEvaluationRepository extends JpaRepository<MlModelEvaluation, Long> {
    List<MlModelEvaluation> findByUsernameAndTaskTypeOrderByEvaluatedAtDesc(String username, String taskType);
    List<MlModelEvaluation> findByUsernameOrderByEvaluatedAtDesc(String username);
}
