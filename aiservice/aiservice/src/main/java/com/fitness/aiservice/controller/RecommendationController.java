package com.fitness.aiservice.controller;

import com.fitness.aiservice.model.Recommendation;
import com.fitness.aiservice.service.RecommendationService;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/recommendations")
public class RecommendationController {
    private final RecommendationService recommendationService;

    public RecommendationController(RecommendationService recommendationService) {
        this.recommendationService = recommendationService;
    }

    @GetMapping("/user/{userId}")
    public ResponseEntity<List<Recommendation>> getUserRecommendation(@PathVariable String userId, @AuthenticationPrincipal Jwt jwt) {
        if (!userId.equals(jwt.getSubject())) return ResponseEntity.status(403).build();
        List<Recommendation> recs = recommendationService.getUserRecommendation(userId);
        return ResponseEntity.ok(recs != null ? recs : List.of());
    }

    @GetMapping("/activity/{activityId}")
    public ResponseEntity<Recommendation> getActivityRecommendation(@PathVariable String activityId, @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.of(recommendationService.getActivityRecommendation(activityId, jwt.getSubject()));
    }
}
