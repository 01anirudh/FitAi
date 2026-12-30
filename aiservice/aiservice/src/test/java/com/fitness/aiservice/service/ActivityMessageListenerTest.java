package com.fitness.aiservice.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fitness.aiservice.controller.RecommendationController;
import com.fitness.aiservice.model.Recommendation;
import com.fitness.aiservice.repository.RecommendationRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ActivityMessageListenerTest {
    final RecommendationRepository repo = mock(RecommendationRepository.class);
    final GeminiAIService ai = mock(GeminiAIService.class);
    final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    final ActivityMessageListener listener = new ActivityMessageListener(repo, ai, new ObjectMapper(), metrics);
    final Message event = new Message("""
        {"id":"a1","userId":"alice","duration":12,"type":"RUNNING","caloriesBurned":50}
        """.getBytes());

    ActivityMessageListenerTest() {
        when(ai.buildFitnessPrompt("RUNNING",12,50,null)).thenReturn("prompt");
        when(ai.generateRecommendation("prompt")).thenReturn("json");
        when(ai.parseRecommendationResponse("json")).thenReturn(
            new GeminiAIService.ParsedRecommendation("ok", List.of(), List.of(), List.of()));
    }

    @Test void rejectsInvalidWithoutCallingProvider() {
        event.getMessageProperties().setHeader("schemaVersion", 2);
        for (Message bad : List.of(event, new Message("{}".getBytes()), new Message(new byte[33000]))) {
            assertThrows(AmqpRejectAndDontRequeueException.class, () -> listener.receiveActivityMessage(bad));
        }
        verifyNoInteractions(ai, repo);
    }

    @Test void transientFailureHasABudget() {
        when(ai.generateRecommendation("prompt")).thenThrow(new GeminiAIService.ProviderFailure());
        assertThrows(AmqpRejectAndDontRequeueException.class, () -> listener.receiveActivityMessage(event));
        verify(ai,times(3)).generateRecommendation("prompt");
        assertEquals(2, metrics.counter("recommendation.retries").count());
        verify(repo, never()).insert(any(Recommendation.class));
    }

    @Test void permanentFailureIsNotRetried() {
        when(ai.generateRecommendation("prompt")).thenThrow(new IllegalArgumentException());
        assertThrows(AmqpRejectAndDontRequeueException.class, () -> listener.receiveActivityMessage(event));
        verify(ai).generateRecommendation("prompt");
    }

    @Test void concurrentInsertAndRedelivery() throws Exception {
        var winner = new AtomicReference<Recommendation>();
        var barrier = new CyclicBarrier(2);
        when(repo.insert(any(Recommendation.class))).thenAnswer(call -> {
            Recommendation rec = call.getArgument(0);
            barrier.await(5, TimeUnit.SECONDS);
            if (!winner.compareAndSet(null, rec)) throw new DuplicateKeyException("concurrent");
            return rec;
        });
        when(repo.findById("activity:a1")).thenAnswer(call -> Optional.of(winner.get()));
        var pool = Executors.newFixedThreadPool(2);
        try {
            Runnable delivery = () -> listener.receiveActivityMessage(event);
            var first = pool.submit(delivery);
            var second = pool.submit(delivery);
            first.get(8,TimeUnit.SECONDS);
            second.get(8,TimeUnit.SECONDS);
            assertEquals("activity:a1", winner.get().getId());
            when(repo.findByActivityId("a1")).thenReturn(Optional.of(winner.get()));
            delivery.run();
            verify(ai,times(2)).generateRecommendation("prompt");
            assertEquals(1, metrics.counter("recommendation.stored").count());
            assertEquals(2, metrics.counter("recommendation.duplicates").count());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void malformedResponseIsNeverPersistedAsSuccess() {
        var real = new GeminiAIService();
        assertThrows(GeminiAIService.ProviderFailure.class, () -> real.parseRecommendationResponse("{}"));
        assertThrows(GeminiAIService.ProviderFailure.class, () -> real.parseRecommendationResponse(null));
        assertEquals("ok", real.parseRecommendationResponse("""
            {"recommendation":"ok","safety":[],"improvements":[],"suggestions":[]}
            """).recommendation());
    }

    @Test void readsUseTheTokenSubject() {
        Jwt jwt = Jwt.withTokenValue("test").header("alg","test").subject("bob").build();
        var controller = new RecommendationController(new RecommendationService(repo));
        assertEquals(403,controller.getUserRecommendation("alice",jwt).getStatusCode().value());
        assertEquals(404,controller.getActivityRecommendation("a1",jwt).getStatusCode().value());
        verify(repo).findByActivityIdAndUserId("a1","bob");
        verifyNoMoreInteractions(repo);
    }
}
