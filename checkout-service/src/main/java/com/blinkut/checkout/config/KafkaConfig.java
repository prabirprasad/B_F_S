package com.blinkut.checkout.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;

import java.util.Map;

@Configuration
@ConditionalOnExpression("'\${BLINKUT_TRANSPORT:kafka}' == 'kafka'")
@ConditionalOnProperty(prefix = "blinkut.checkout", name = "outbox-relay-enabled", havingValue = "true", matchIfMissing = true)
public class KafkaConfig {

    @Bean
    NewTopic checkoutOrdersTopic(CheckoutProperties properties) {
        return TopicBuilder.name(properties.ordersTopic())
                .partitions(properties.ordersTopicPartitions())
                .replicas(1)
                .build();
    }

    @Bean
    ProducerFactory<String, String> checkoutProducerFactory(KafkaProperties kafkaProperties) {
        Map<String, Object> props = kafkaProperties.buildProducerProperties(null);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        return new DefaultKafkaProducerFactory<>(props);
    }

    @Bean
    KafkaTemplate<String, String> checkoutKafkaTemplate(ProducerFactory<String, String> checkoutProducerFactory) {
        return new KafkaTemplate<>(checkoutProducerFactory);
    }
}
