package com.fitAI.acitvityservice.service;

import com.fitAI.acitvityservice.ActivityRepository;
import com.fitAI.acitvityservice.model.Activity;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "activity.relay.enabled", matchIfMissing = true)
@EnableScheduling
public class ActivityPublisher {
    private static final Logger log = LoggerFactory.getLogger(ActivityPublisher.class);
    private final ActivityRepository repository;
    private final MongoTemplate mongo;
    private final RabbitTemplate rabbit;
    private final MeterRegistry metrics;
    @Value("${rabbitmq.exchange.name}")
    private String exchange;
    @Value("${rabbitmq.routing.key}")
    private String routingKey;

    public ActivityPublisher(ActivityRepository repository, MongoTemplate mongo, RabbitTemplate rabbit,
                             MeterRegistry metrics) {
        this.repository = repository;
        this.mongo = mongo;
        this.rabbit = rabbit;
        this.metrics = metrics;
        rabbit.setMandatory(true);
    }

    @Scheduled(fixedDelayString = "${activity.publish-delay-ms:5000}")
    public void relay() {
        for (Activity activity : repository.findTop25ByPublishPendingTrueOrderByCreatedAtAsc()) {
            CorrelationData receipt = new CorrelationData();
            try {
                rabbit.convertAndSend(exchange, routingKey, activity, message -> {
                    message.getMessageProperties().setMessageId(activity.getId());
                    message.getMessageProperties().setHeader("schemaVersion", 1);
                    return message;
                }, receipt);
                if (!receipt.getFuture().get(8, TimeUnit.SECONDS).isAck() || receipt.getReturned() != null) {
                    metrics.counter("activity.publish", "outcome", "unconfirmed").increment();
                    continue;
                }
                mongo.updateFirst(Query.query(Criteria.where("_id").is(activity.getId())
                        .and("publishPending").is(true)), new Update().unset("publishPending"), Activity.class);
                metrics.counter("activity.publish", "outcome", "confirmed").increment();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception failure) {
                metrics.counter("activity.publish", "outcome", "failed").increment();
                log.warn("event=publish_pending correlation={} cause={}", receipt.getId(),
                        failure.getClass().getSimpleName());
            }
        }
    }
}
