package com.fitness.aiservice;

import com.fitness.aiservice.repository.RecommendationRepository;
import com.fitness.aiservice.service.GeminiAIService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "spring.rabbitmq.listener.simple.auto-startup=true",
        "rabbitmq.queue.name=fit.test.activities",
        "rabbitmq.exchange.name=fit.test.events",
        "spring.data.mongodb.database=fit_test"
})
@EnabledIfEnvironmentVariable(named = "FIT_INTEGRATION", matches = "true")
class BrokerIntegrationTest {
    @Autowired RabbitTemplate rabbit;
    @Autowired RecommendationRepository repository;
    @MockBean GeminiAIService gemini;

    @Test void duplicateDeliveryAndDeadLetter() {
        String id = UUID.randomUUID().toString();
        var message = new Message(("""
                {"id":"%s","userId":"test","type":"RUNNING","duration":10,"caloriesBurned":45}
                """).formatted(id).getBytes());
        when(gemini.buildFitnessPrompt("RUNNING",10,45,null)).thenReturn("fixture");
        when(gemini.generateRecommendation("fixture")).thenReturn("json");
        when(gemini.parseRecommendationResponse("json")).thenReturn(
                new GeminiAIService.ParsedRecommendation("ok", List.of(), List.of(), List.of()));
        rabbit.send("fit.test.events","activity.routing",message);
        rabbit.send("fit.test.events","activity.routing",message);
        rabbit.send("fit.test.events","activity.routing",new Message("{}".getBytes()));
        var rejected = rabbit.receive("fit.test.activities.dead",15000);
        assertNotNull(rejected);
        assertArrayEquals("{}".getBytes(),rejected.getBody());
        await().atMost(Duration.ofSeconds(10)).until(() -> repository.findById("activity:"+id).isPresent());
        verify(gemini, times(1)).generateRecommendation("fixture");
        repository.deleteById("activity:"+id);
    }
}
