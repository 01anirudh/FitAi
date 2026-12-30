package com.fitAI.acitvityservice.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitMQConfig {

    @Value("${rabbitmq.exchange.name}")
    private String exchange;

    @Value("${rabbitmq.queue.name}")
    private String queue;

    @Value("${rabbitmq.routing.key}")
    private String routingKey;

    @Value("${spring.rabbitmq.uri}")
    private String rabbitmqUri;

    @Bean
    public CachingConnectionFactory connectionFactory() throws Exception {
        java.net.URI uri = java.net.URI.create(rabbitmqUri);
        com.rabbitmq.client.ConnectionFactory rabbit = new com.rabbitmq.client.ConnectionFactory();
        rabbit.setUri(uri);
        if ("amqps".equals(uri.getScheme())) {
            rabbit.useSslProtocol(javax.net.ssl.SSLContext.getDefault());
            rabbit.enableHostnameVerification();
        } else if (!"amqp".equals(uri.getScheme()) ||
                !java.util.Set.of("localhost", "127.0.0.1", "rabbitmq").contains(uri.getHost())) {
            throw new IllegalArgumentException("Use amqps for remote brokers");
        }
        rabbit.setConnectionTimeout(5000);
        rabbit.setHandshakeTimeout(5000);
        CachingConnectionFactory factory = new CachingConnectionFactory(rabbit);
        factory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
        factory.setPublisherReturns(true);
        return factory;
    }

    @Bean
    public Queue deadLetters() { return new Queue(queue + ".dead", true); }

    @Bean
    public TopicExchange deadExchange() { return new TopicExchange(exchange + ".dead"); }

    @Bean
    public Binding deadBinding() {
        return BindingBuilder.bind(deadLetters()).to(deadExchange()).with(routingKey);
    }

    @Bean
    public Queue activityQueue() {
        return org.springframework.amqp.core.QueueBuilder.durable(queue)
                .deadLetterExchange(exchange + ".dead")
                .deadLetterRoutingKey(routingKey).build();
    }

    @Bean
    public TopicExchange exchange() {
        return new TopicExchange(exchange);
    }

    @Bean
    public Binding binding() {
        return BindingBuilder.bind(activityQueue())
                .to(exchange())
                .with(routingKey);
    }

    @Bean
    public MessageConverter jsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }
}
