package com.bigdata.sec.service.repository.jpa;

import com.bigdata.sec.service.entity.AnalysisFeedbackEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AnalysisFeedbackJpaRepository extends JpaRepository<AnalysisFeedbackEntity, Long> {

    @Query(value = "SELECT DISTINCT entity_value FROM analysis_feedback WHERE action = 'dismiss'",
           nativeQuery = true)
    List<String> findDistinctDismissedEntityValues();
}
