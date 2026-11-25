package edu.pd.authservice.audit;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnProperty(name = "auth.audit.kafka.enabled", havingValue = "true")
public class KafkaLoginAudit {
    private static final Logger LOG = LoggerFactory.getLogger(KafkaLoginAudit.class);

    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final String topic;

    public KafkaLoginAudit(KafkaTemplate<String, String> kafka, JsonMapper json,
                           @Value("${auth.audit.kafka.topic}") String topic) {
        this.kafka = kafka;
        this.json = json;
        this.topic = topic;
    }

    @TransactionalEventListener
    public void publish(LoginSucceeded login) {
        String userId = login.userId().toString();
        try {
            String payload = json.writeValueAsString(Map.of(
                    "event_id", login.eventId().toString(),
                    "event_type", "auth.login",
                    "producer_service", "AUTH",
                    "occurred_at", login.occurredAt().toString(),
                    "payload", Map.of("actor_id", userId, "subject_user_id", userId, "result", "OK")
            ));
            kafka.send(topic, userId, payload).whenComplete((result, error) -> {
                if (error != null) logFailure(login, error);
            });
        } catch (RuntimeException error) {
            logFailure(login, error);
        }
    }

    private void logFailure(LoginSucceeded login, Throwable error) {
        LOG.warn("Could not publish AUTH audit event {} to {}", login.eventId(), topic, error);
    }
}
