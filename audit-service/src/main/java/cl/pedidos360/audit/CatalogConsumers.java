package cl.pedidos360.audit;

import cl.pedidos360.common.config.RabbitTopologyConfiguration;
import cl.pedidos360.common.events.ProductoEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consumidor RabbitMQ del flujo de catálogo (productor: catalog-service).
 *
 * Si el mensaje es inválido, el listener lanza excepción: Spring reintenta 4 veces y luego lo
 * rechaza sin reencolar (default-requeue-rejected=false). La cola tiene un dead-letter exchange,
 * así que RabbitMQ lo mueve a pedidos360.catalog.dlq, donde inspectDeadLetter lo registra en el log.
 */
@Component
class CatalogConsumers {
    private static final Logger log = LoggerFactory.getLogger(CatalogConsumers.class);
    private final CatalogAuditRepository catalogAudit;
    private final ObjectMapper mapper;

    CatalogConsumers(CatalogAuditRepository catalogAudit, ObjectMapper mapper) {
        this.catalogAudit = catalogAudit;
        this.mapper = mapper;
    }

    @RabbitListener(queues = RabbitTopologyConfiguration.CATALOG_AUDIT_QUEUE)
    @Transactional
    void consume(String payload) {
        ProductoEvent event = readAndValidate(payload);
        if (catalogAudit.existsById(event.eventId())) {
            log.info("Evento de catálogo repetido {} omitido", event.eventId());
            return;
        }
        catalogAudit.save(new CatalogAuditRecord(event.eventId(), event.productoId(), event.tipo(),
                event.nombre(), event.precio(), event.usuarioId(), event.fecha()));
        log.info("Evento RabbitMQ {} registrado para producto {}", event.tipo(), event.productoId());
    }

    @RabbitListener(queues = RabbitTopologyConfiguration.CATALOG_DLQ)
    void inspectDeadLetter(Message message) {
        log.error("Mensaje de catálogo enviado a {} (muertes={}): {}",
                RabbitTopologyConfiguration.CATALOG_DLQ,
                message.getMessageProperties().getXDeathHeader(),
                new String(message.getBody(), java.nio.charset.StandardCharsets.UTF_8));
    }

    private ProductoEvent readAndValidate(String payload) {
        try {
            ProductoEvent event = mapper.readValue(payload, ProductoEvent.class);
            ProductoEvent.validate(event);
            return event;
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("El mensaje de catálogo no es un JSON válido.", exception);
        }
    }
}
