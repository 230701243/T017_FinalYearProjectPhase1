package com.financeapp.repository;

import com.financeapp.model.AnomalyAlert;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AnomalyAlertRepository extends JpaRepository<AnomalyAlert, Long> {
    List<AnomalyAlert> findByUsernameOrderByDetectedAtDesc(String username);
    List<AnomalyAlert> findByUsernameAndAcknowledgedFalseOrderByDetectedAtDesc(String username);
}
