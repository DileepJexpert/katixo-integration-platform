package com.katixo.integration.sfdcresponse.adapter.in.kafka;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.katixo.integration.platform.messaging.PoisonMessageException;
import com.katixo.integration.sfdcresponse.application.SfdcResponseService;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Consume decisions/failure notifications and fan them out to the per-org SFDC response. */
@Component
public class SfdcNotificationConsumer {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

    private final SfdcResponseService service;
    private final ObjectMapper objectMapper;

    public SfdcNotificationConsumer(SfdcResponseService service, ObjectMapper objectMapper) {
        this.service = service;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(
            topics = "${katixo.sfdc-response.notify-topic:sfdc.response.notify.v1}",
            groupId = "${katixo.sfdc-response.group:sfdc-response}")
    public void onMessage(String json) {
        Map<String, Object> notification;
        try {
            notification = objectMapper.readValue(json, MAP);
        } catch (Exception e) {
            throw new PoisonMessageException("sfdc-response could not deserialize", e);
        }
        service.onNotification(notification);
    }
}
