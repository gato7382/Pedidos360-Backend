package cl.pedidos360.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import cl.pedidos360.common.events.PedidoEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Prueba el armado del aviso y el rechazo de mensajes inválidos (que terminan en la DLQ). */
class NotificationConsumerTest {
    private final NotificationConsumer consumer =
            new NotificationConsumer(new ObjectMapper().findAndRegisterModules());

    @Test
    void armaElMensajeConElEstadoNuevo() {
        PedidoEvent event = new PedidoEvent(UUID.randomUUID(), "PEDIDO_EN_PREPARACION", 1,
                Instant.parse("2026-12-09T10:00:00Z"), "fad5ca26", "c1", new BigDecimal("1000"),
                null, "ACEPTADO", "EN_PREPARACION", null, "APP", "Melipilla", "SUC-01");
        assertEquals("tu pedido fad5ca26 ahora está en preparacion.", NotificationConsumer.mensaje(event));
    }

    @Test
    void rechazaMensajesInvalidosParaQueVayanALaDlq() {
        assertThrows(IllegalArgumentException.class,
                () -> consumer.consume("{\"tipo\": \"EVENTO_INVALIDO\"}"));
        assertThrows(IllegalArgumentException.class, () -> consumer.consume("no es json"));
    }
}
