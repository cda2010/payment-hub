package com.m2i.omnicanal.presentation.transfer;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;

import java.util.HashMap;
import java.util.Map;

/**
 * La configuration Kafka automatique est exclue de l'application.
 * Cette fabrique ne sert que le topic des virements et n'empêche pas le démarrage
 * si le courtier est arrêté : le conteneur réessaie.
 */
@Configuration
@EnableKafka
@Lazy(false)
public class TransferKafkaConfig {

    private static final Logger log = LoggerFactory.getLogger(TransferKafkaConfig.class);

    @Bean
    @Lazy(false)
    public TransferOrderListener transferOrderListener(
            ObjectMapper json,
            @Value("${omnicanal.transfer.callback-url:http://127.0.0.1:8080/api/v1/internal/omnicanal/transfer-result}") String callbackUrl,
            @Value("${omnicanal.transfer.callback-token:dev-transfer-callback}") String callbackToken,
            @Value("${server.port:5981}") int port
    ) {
        log.info("écoute du topic payment.omnicanal.transfer");
        return new TransferOrderListener(json, callbackUrl, callbackToken, port);
    }

    @Bean
    public ConsumerFactory<String, String> transferConsumerFactory() {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9092");
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "omnicanal-transfer");
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        return new DefaultKafkaConsumerFactory<>(props);
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, String> kafkaListenerContainerFactory() {
        ConcurrentKafkaListenerContainerFactory<String, String> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(transferConsumerFactory());
        factory.getContainerProperties().setMissingTopicsFatal(false);
        factory.setConcurrency(4);
        return factory;
    }
}
