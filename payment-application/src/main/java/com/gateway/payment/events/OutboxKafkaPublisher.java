package com.gateway.payment.events;

import com.gateway.payment.events.domain.DomainOutbox;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

/**
 * Publication optionnelle outbox → Kafka (multi-consommateurs).
 * Activé via {@code gateway.events.kafka-enabled=true}.
 */
@Component
public class OutboxKafkaPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxKafkaPublisher.class);

    private final GatewayEventsProperties properties;
    private volatile KafkaProducer<String, String> producer;
    private volatile KafkaProducer<String, String> transferProducer;

    public OutboxKafkaPublisher(GatewayEventsProperties properties) {
        this.properties = properties;
    }

    public boolean enabled() {
        return properties.kafkaEnabled();
    }

    /**
     * Accusé du courtier exigé. N'est pas soumis au drapeau kafka général :
     * sans accusé, l'outbox reste en attente.
     */
    public void publishTransfer(DomainOutbox row) {
        if (row == null) {
            return;
        }
        try {
            String key = row.getAggregateId();
            KafkaProducer<String, String> p = transferProducer();
            p.send(new ProducerRecord<>(transferTopic(), key, row.getPayloadJson()))
                    .get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("Échec publish virement Kafka: " + e.getMessage(), e);
        }
    }

    public void publish(DomainOutbox row) {
        if (!enabled() || row == null) {
            return;
        }
        try {
            KafkaProducer<String, String> p = producer();
            String key = row.getAggregateType() + ":" + row.getAggregateId();
            String value = "{\"eventId\":\"" + row.getEventId()
                    + "\",\"eventType\":\"" + row.getEventType()
                    + "\",\"aggregateType\":\"" + row.getAggregateType()
                    + "\",\"aggregateId\":\"" + row.getAggregateId()
                    + "\",\"tenantId\":" + jsonStr(row.getTenantId())
                    + ",\"payload\":" + (row.getPayloadJson() != null ? row.getPayloadJson() : "{}")
                    + "}";
            p.send(new ProducerRecord<>(properties.kafkaTopic(), key, value)).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("Échec publish Kafka outbox: " + e.getMessage(), e);
        }
    }

    private String transferTopic() {
        return "payment.omnicanal.transfer";
    }

    private KafkaProducer<String, String> transferProducer() {
        KafkaProducer<String, String> existing = transferProducer;
        if (existing != null) {
            return existing;
        }
        synchronized (this) {
            if (transferProducer == null) {
                Properties props = new Properties();
                props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, properties.kafkaBootstrapServers());
                props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
                props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
                props.put(ProducerConfig.ACKS_CONFIG, "all");
                props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
                props.put(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, "1");
                props.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, "2000");
                props.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, "4000");
                props.put(ProducerConfig.RETRIES_CONFIG, "3");
                props.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, "8000");
                transferProducer = new KafkaProducer<>(props);
                log.info("Producteur virement Kafka → {} topic={}",
                        properties.kafkaBootstrapServers(), transferTopic());
            }
            return transferProducer;
        }
    }

    private KafkaProducer<String, String> producer() {
        KafkaProducer<String, String> existing = producer;
        if (existing != null) {
            return existing;
        }
        synchronized (this) {
            if (producer == null) {
                Properties props = new Properties();
                props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, properties.kafkaBootstrapServers());
                props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
                props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
                props.put(ProducerConfig.ACKS_CONFIG, "1");
                props.put(ProducerConfig.LINGER_MS_CONFIG, "5");
                producer = new KafkaProducer<>(props);
                log.info("Outbox Kafka producer → {} topic={}",
                        properties.kafkaBootstrapServers(), properties.kafkaTopic());
            }
            return producer;
        }
    }

    @PreDestroy
    void close() {
        KafkaProducer<String, String> p = producer;
        if (p != null) {
            p.close();
        }
        KafkaProducer<String, String> transfer = transferProducer;
        if (transfer != null) {
            transfer.close();
        }
    }

    private static String jsonStr(String s) {
        if (s == null) {
            return "null";
        }
        return "\"" + s.replace("\"", "\\\"") + "\"";
    }
}
