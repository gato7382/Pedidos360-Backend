package cl.pedidos360.report;

import cl.pedidos360.common.config.RabbitTopologyConfiguration;
import cl.pedidos360.common.events.PedidoEvent;
import cl.pedidos360.common.events.PedidoEventValidator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Tercer flujo RabbitMQ: notificaciones al cliente.
 * Cada cambio de estado de un pedido llega a pedidos360.notificaciones.queue y se arma
 * el aviso para el cliente. Si el mensaje no es válido, se reintenta 4 veces y RabbitMQ
 * lo mueve a pedidos360.notificaciones.dlq, donde se registra con log.error.
 */
@Component
class NotificationConsumer {
    private static final Logger log = LoggerFactory.getLogger(NotificationConsumer.class);
    private final ObjectMapper mapper;

    NotificationConsumer(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @RabbitListener(queues = RabbitTopologyConfiguration.NOTIFICATION_QUEUE)
    void consume(String payload) {
        PedidoEvent event = readAndValidate(payload);
        log.info("Notificación para cliente {}: {}", event.clienteId(), mensaje(event));
    }

    @RabbitListener(queues = RabbitTopologyConfiguration.NOTIFICATION_DLQ)
    void inspectDeadLetter(Message message) {
        log.error("Notificación enviada a {} (muertes={}): {}",
                RabbitTopologyConfiguration.NOTIFICATION_DLQ,
                message.getMessageProperties().getXDeathHeader(),
                new String(message.getBody(), java.nio.charset.StandardCharsets.UTF_8));
    }

    static String mensaje(PedidoEvent event) {
        String estado = event.estadoEfectivo().replace('_', ' ').toLowerCase(java.util.Locale.ROOT);
        return "tu pedido " + event.pedidoId() + " ahora está " + estado + ".";
    }

    private PedidoEvent readAndValidate(String payload) {
        try {
            PedidoEvent event = mapper.readValue(payload, PedidoEvent.class);
            PedidoEventValidator.validate(event);
            return event;
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("El mensaje no contiene un evento JSON válido.", exception);
        }
    }
}
