package cl.pedidos360.common.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProductoEventTest {

    private static ProductoEvent evento(String tipo, String productoId) {
        return new ProductoEvent(UUID.randomUUID(), tipo, Instant.now(), productoId,
                "Café", "Bebidas", new BigDecimal("4990"), "usuario-1");
    }

    @Test
    void routingKeySegunTipo() {
        assertThat(evento(ProductoEvent.CREADO, "p1").routingKey()).isEqualTo("producto.creado");
        assertThat(evento(ProductoEvent.ACTUALIZADO, "p1").routingKey()).isEqualTo("producto.actualizado");
        assertThat(evento(ProductoEvent.ELIMINADO, "p1").routingKey()).isEqualTo("producto.eliminado");
    }

    @Test
    void eventoCompletoEsValido() {
        assertThatCode(() -> ProductoEvent.validate(evento(ProductoEvent.CREADO, "p1"))).doesNotThrowAnyException();
    }

    @Test
    void rechazaTipoDesconocido() {
        assertThatThrownBy(() -> ProductoEvent.validate(evento("PRODUCTO_VENDIDO", "p1")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rechazaEventoSinProducto() {
        assertThatThrownBy(() -> ProductoEvent.validate(evento(ProductoEvent.CREADO, " ")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("productoId");
    }
}
