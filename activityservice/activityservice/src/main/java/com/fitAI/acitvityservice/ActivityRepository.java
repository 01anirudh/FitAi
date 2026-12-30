package com.fitAI.acitvityservice;

import com.fitAI.acitvityservice.model.Activity;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;

public interface ActivityRepository extends MongoRepository<Activity,String> {
    java.util.Optional<Activity> findByIdAndUserId(String id, String userId);
    List<Activity> findTop25ByPublishPendingTrueOrderByCreatedAtAsc();
    List<Activity> findByUserId(String userId);
}
