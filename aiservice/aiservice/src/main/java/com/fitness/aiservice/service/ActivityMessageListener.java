package com.fitness.aiservice.service;

import com.fitness.aiservice.model.Activity;
import com.fitness.aiservice.model.Recommendation;
import com.fitness.aiservice.repository.RecommendationRepository;

import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.retry.support.RetryTemplate;
import java.util.List;

@Service
public class ActivityMessageListener {
    private static final Logger log = LoggerFactory.getLogger(ActivityMessageListener.class);
    private final RecommendationRepository repository;
    private final GeminiAIService gemini;
    private final ObjectMapper mapper;
    private final MeterRegistry metrics;
    private final RetryTemplate retry = RetryTemplate.builder().maxAttempts(3)
            .exponentialBackoff(250, 2, 1000)
            .retryOn(List.of(GeminiAIService.ProviderFailure.class, TransientDataAccessException.class,
                    org.springframework.dao.DataAccessResourceFailureException.class,
                    com.mongodb.MongoTimeoutException.class)).build();

    public ActivityMessageListener(RecommendationRepository repository, GeminiAIService gemini,
                                   ObjectMapper mapper, MeterRegistry metrics) {
        this.repository = repository;
        this.gemini = gemini;
        this.mapper = mapper;
        this.metrics = metrics;
    }

    @RabbitListener(queues = "${rabbitmq.queue.name}")
    public void receiveActivityMessage(Message message) {
        var sample = io.micrometer.core.instrument.Timer.start(metrics);
        String correlation = java.util.UUID.randomUUID().toString();
        try {
            Object version = message.getMessageProperties().getHeaders().getOrDefault("schemaVersion", 1);
            if (!Integer.valueOf(1).equals(version) || message.getBody().length > 32768)
                throw new IllegalArgumentException();
            Activity event = mapper.readValue(message.getBody(), Activity.class);
            if (event.getId() == null || event.getId().isBlank() || event.getUserId() == null ||
                    event.getUserId().isBlank() || event.getType() == null || event.getType().isBlank() ||
                    event.getDuration() == null || event.getDuration() < 1 || event.getDuration() > 1440 ||
                    event.getCaloriesBurned() == null || event.getCaloriesBurned() < 0)
                throw new IllegalArgumentException();
            retry.execute(context -> {
                if (context.getRetryCount() > 0) metrics.counter("recommendation.retries").increment();
                process(event);
                return null;
            });
        } catch (Exception error) {
            metrics.counter("recommendation.rejected").increment();
            log.warn("event=activity_rejected correlation={} cause={}", correlation, error.getClass().getSimpleName());
            throw new AmqpRejectAndDontRequeueException("Activity processing failed");
        } finally {
            sample.stop(metrics.timer("recommendation.processing"));
        }
    }

    private void process(Activity activity) {
        var existing = repository.findByActivityId(activity.getId());
        if (existing.isPresent()) {
            if (!activity.getUserId().equals(existing.get().getUserId())) throw new IllegalArgumentException();
            metrics.counter("recommendation.duplicates").increment();
            return;
        }
        String prompt = gemini.buildFitnessPrompt(activity.getType(), activity.getDuration(),
                activity.getCaloriesBurned(), activity.getAdditionalMetrics());
        var parsed = gemini.parseRecommendationResponse(gemini.generateRecommendation(prompt));
        Recommendation rec = new Recommendation();
        // MongoDB's unique _id arbitrates concurrent deliveries. Never overwrite a winner.
        rec.setId("activity:" + activity.getId());
        rec.setActivityId(activity.getId());
        rec.setUserId(activity.getUserId());
        rec.setActivityType(activity.getType());
        rec.setRecommendation(parsed.recommendation());
        rec.setImprovements(parsed.improvements());
        rec.setSuggestions(parsed.suggestions());
        rec.setSafety(parsed.safety());
        rec.setCreatedAt(LocalDateTime.now());
        try {
            repository.insert(rec);
            metrics.counter("recommendation.stored").increment();
        } catch (DuplicateKeyException race) {
            repository.findById(rec.getId()).filter(row -> activity.getId().equals(row.getActivityId())
                    && activity.getUserId().equals(row.getUserId())).orElseThrow(() -> race);
            metrics.counter("recommendation.duplicates").increment();
        }
    }
}
