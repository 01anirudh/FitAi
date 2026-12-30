package com.fitAI.acitvityservice.service;

import com.fitAI.acitvityservice.ActivityRepository;
import com.fitAI.acitvityservice.dto.ActivityResponse;
import com.fitAI.acitvityservice.dto.ActivityRequest;
import com.fitAI.acitvityservice.model.Activity;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

@Service
public class AcitvityService {

    private final ActivityRepository activityRepository;

    public AcitvityService(ActivityRepository activityRepository) {
        this.activityRepository = activityRepository;
    }

    public ActivityResponse trackActivity(ActivityRequest request) {

        int calories = (request.getCaloriesBurned() != null && request.getCaloriesBurned() > 0)
                ? request.getCaloriesBurned()
                : calculateCaloriesBurned(String.valueOf(request.getType()), request.getDuration());

        Activity activity = Activity.builder()
                .userId(request.getUserId())
                .type(request.getType())
                .duration(request.getDuration())
                .caloriesBurned(calories)
                .startTime(request.getStartTime())
                .additionalMetrics(request.getAdditionalMetrics())
                .build();

        activity.queueEvent();
        return mapToResponse(activityRepository.save(activity));
    }

    private int calculateCaloriesBurned(String type, Integer duration) {
        if (type == null || duration == null || duration <= 0) return 0;
        
        double metValue = 5.0; // Default MET for general activity
        String t = type.toLowerCase();
        
        if (t.contains("run") || t.contains("jog")) {
            metValue = 9.8;
        } else if (t.contains("cycl") || t.contains("bik")) {
            metValue = 7.5;
        } else if (t.contains("swim")) {
            metValue = 8.0;
        } else if (t.contains("walk")) {
            metValue = 3.5;
        } else if (t.contains("yoga") || t.contains("pilat")) {
            metValue = 2.5;
        } else if (t.contains("weight") || t.contains("lift") || t.contains("strength")) {
            metValue = 6.0;
        } else if (t.contains("hiit") || t.contains("cross")) {
            metValue = 8.0;
        }
        
        // Formula: Calories = MET * Weight(kg) * (Duration / 60)
        // Using average weight of 70kg as baseline
        double weightKg = 70.0;
        
        return (int) (metValue * weightKg * ((double) duration / 60.0));
    }

    private ActivityResponse mapToResponse(Activity activity) {
        ActivityResponse response = new ActivityResponse();
        response.setId(activity.getId());
        response.setUserId(activity.getUserId());
        response.setType(activity.getType());
        response.setDuration(activity.getDuration());
        response.setCaloriesBurned(activity.getCaloriesBurned());
        response.setAdditionalMetrics(activity.getAdditionalMetrics());
        response.setStartTime(activity.getStartTime());
        response.setCreatedAt(activity.getCreatedAt());
        response.setUpdatedAt(activity.getUpdatedAt());
        return response;
    }

    public List<ActivityResponse> getUserActivities(String userId) {
        List<Activity> activities = activityRepository.findByUserId(userId);
        return activities.stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    public java.util.Optional<ActivityResponse> getUserActivityById(String activityId, String owner) {
        return activityRepository.findByIdAndUserId(activityId, owner).map(this::mapToResponse);
    }
}
