package com.financeapp.repository;

import com.financeapp.model.UserCategoryRule;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface UserCategoryRuleRepository extends JpaRepository<UserCategoryRule, Long> {
    List<UserCategoryRule> findByUsernameOrderByPriorityAscCreatedAtDesc(String username);
    List<UserCategoryRule> findByUsernameAndActiveTrueOrderByPriorityAsc(String username);
}
