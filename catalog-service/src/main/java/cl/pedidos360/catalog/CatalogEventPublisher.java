package cl.pedidos360.catalog;

import cl.pedidos360.common.config.RabbitTopologyConfiguration;
import cl.pedidos360.common.events.ProductoEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Productor RabbitMQ de catalog-service.
 *
 * ProductController publica un ProductoEvent dentro de la transacción; este listener lo recibe
 * solo DESPUÉS del commit (AFTER_COMMIT). Así nunca se anuncia en RabbitMQ un cambio que
 * PostgreSQL terminó rechazando.
 *
 * El mensaje va al exchange topic pedidos360.catalog con routing key producto.creado /
 * producto.actualizado / producto.eliminado, y el binding producto.* lo deja en la cola
 * pedidos360.catalog.audit.queue, que consume audit-service.
 */
@Component
class CatalogEventPublisher {
    private static final Logger log = LoggerFactory.getLogger(CatalogEventPublisher.class);
    private final RabbitTemplate rabbit;
    private final ObjectMapper mapper;

    CatalogEventPublisher(RabbitTemplate rabbit, ObjectMapper mapper) {
        this.rabbit = rabbit;
        this.mapper = mapper;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void publish(ProductoEvent event) {
        try {
            CorrelationData confirmation = new CorrelationData(event.eventId().toString());
            rabbit.convertAndSend(RabbitTopologyConfiguration.CATALOG_EXCHANGE, event.routingKey(),
                    mapper.writeValueAsString(event), confirmation);
            // Publisher confirm: RabbitMQ responde ack cuando el mensaje quedó guardado en la cola.
            if (!confirmation.getFuture().get(10, TimeUnit.SECONDS).isAck()) {
                throw new IllegalStateException("RabbitMQ no confirmó la publicación.");
            }
            log.info("Evento {} del producto {} publicado en RabbitMQ ({})",
                    event.tipo(), event.productoId(), event.routingKey());
        } catch (Exception exception) {
            // El producto ya quedó guardado; solo se pierde la notificación, y queda en el log.
            log.error("No se pudo publicar el evento {} del producto {} en RabbitMQ",
                    event.tipo(), event.productoId(), exception);
        }
    }
}
