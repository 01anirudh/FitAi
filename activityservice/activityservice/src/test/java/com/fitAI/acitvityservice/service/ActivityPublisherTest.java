package com.fitAI.acitvityservice.service;

import com.fitAI.acitvityservice.ActivityRepository;
import com.fitAI.acitvityservice.controller.ActivityController;
import com.fitAI.acitvityservice.dto.ActivityRequest;
import com.fitAI.acitvityservice.model.Activity;
import com.fitAI.acitvityservice.model.ActivityType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ActivityPublisherTest {
    final ActivityRepository repo = mock(ActivityRepository.class);

    @Test void retryPendingUntilConfirmed() {
        var mongo = mock(MongoTemplate.class);
        var rabbit = mock(RabbitTemplate.class);
        var publisher = new ActivityPublisher(repo,mongo,rabbit,new SimpleMeterRegistry());
        Activity activity = Activity.builder().id("a1").build();
        when(repo.findTop25ByPublishPendingTrueOrderByCreatedAtAsc()).thenReturn(List.of(activity));
        doThrow(new IllegalStateException()).doAnswer(call -> confirm(call.getArgument(4),false))
                .doAnswer(call -> confirm(call.getArgument(4),true)).when(rabbit)
                .convertAndSend(isNull(String.class), isNull(String.class), eq(activity),
                        any(MessagePostProcessor.class), any(CorrelationData.class));
        publisher.relay();
        publisher.relay();
        verifyNoInteractions(mongo);
        publisher.relay();
        verify(mongo).updateFirst(any(Query.class),any(Update.class),eq(Activity.class));
    }

    private Void confirm(CorrelationData receipt, boolean ack) {
        receipt.getFuture().complete(new CorrelationData.Confirm(ack,null));
        return null;
    }

    @Test void createPersistsPendingAndIgnoresForgedOwner() {
        var controller = new ActivityController(new AcitvityService(repo));
        var jwt = Jwt.withTokenValue("test").header("alg","test").subject("alice").build();
        var input = new ActivityRequest();
        assertEquals(400, controller.trackAcitvity(input,jwt).getStatusCode().value());
        input.setType(ActivityType.RUNNING);
        input.setDuration(20);
        input.setUserId("bob");
        when(repo.save(any(Activity.class))).thenAnswer(call -> {
            Activity saved = call.getArgument(0);
            assertEquals(true, ReflectionTestUtils.getField(saved,"publishPending"));
            return saved;
        });
        assertEquals("alice",controller.trackAcitvity(input,jwt).getBody().getUserId());
        assertEquals(404,controller.getUserActivity("other",jwt).getStatusCode().value());
        verify(repo).findByIdAndUserId("other","alice");
    }
}
