package cl.pedidos360.common.events;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * El validador decide si un mensaje de Kafka/RabbitMQ es procesable.
 * Si lanza excepción, el consumidor falla y el mensaje termina en la DLQ / DLT.
 */
class PedidoEventValidatorTest {

    static PedidoEvent evento(UUID eventId, String tipo, BigDecimal total, List<PedidoEvent.Item> items) {
        return new PedidoEvent(eventId, tipo, 2, Instant.now(), "pedido-1", "cliente-1", total,
                new PedidoEvent.Actor("usuario-1", "CLIENTE"), null, "CREADO", items,
                "WEB", "Santiago", "S1");
    }

    static List<PedidoEvent.Item> unItem() {
        return List.of(new PedidoEvent.Item("p1", "Café", "Bebidas", 2, new BigDecimal("1500")));
    }

    @Test
    void eventoCompletoEsValido() {
        assertThatCode(() -> PedidoEventValidator.validate(
                evento(UUID.randomUUID(), "PEDIDO_CREADO", new BigDecimal("3000"), unItem())))
                .doesNotThrowAnyException();
    }

    @Test
    void rechazaEventoSinId() {
        assertThatThrownBy(() -> PedidoEventValidator.validate(
                evento(null, "PEDIDO_CREADO", BigDecimal.TEN, unItem())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("eventId");
    }

    @Test
    void rechazaTipoDesconocido() {
        assertThatThrownBy(() -> PedidoEventValidator.validate(
                evento(UUID.randomUUID(), "PEDIDO_INVENTADO", BigDecimal.TEN, unItem())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tipo");
    }

    @Test
    void rechazaTotalNegativo() {
        assertThatThrownBy(() -> PedidoEventValidator.validate(
                evento(UUID.randomUUID(), "PEDIDO_CREADO", new BigDecimal("-1"), unItem())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("total");
    }

    @Test
    void versionDosExigeItems() {
        assertThatThrownBy(() -> PedidoEventValidator.validate(
                evento(UUID.randomUUID(), "PEDIDO_CREADO", BigDecimal.TEN, List.of())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("items");
    }

    @Test
    void rechazaEventoNulo() {
        assertThatThrownBy(() -> PedidoEventValidator.validate(null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
