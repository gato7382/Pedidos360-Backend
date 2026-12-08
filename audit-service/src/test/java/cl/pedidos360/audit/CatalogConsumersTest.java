package cl.pedidos360.audit;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Prueba el consumidor RabbitMQ del flujo de catálogo (catalog-service -> audit-service). */
class CatalogConsumersTest {
    private CatalogAuditRepository repository;
    private CatalogConsumers consumers;

    @BeforeEach
    void setUp() {
        repository = mock(CatalogAuditRepository.class);
        consumers = new CatalogConsumers(repository, new ObjectMapper().findAndRegisterModules());
    }

    private static String evento(UUID eventId, String tipo) {
        return """
                {"eventId":"%s","tipo":"%s","fecha":"2026-12-08T12:00:00Z","productoId":"p1",
                 "nombre":"Café","categoria":"Bebidas","precio":4990,"usuarioId":"usuario-1"}
                """.formatted(eventId, tipo);
    }

    @Test
    void registraEventoDeProducto() {
        consumers.consume(evento(UUID.randomUUID(), "PRODUCTO_CREADO"));
        verify(repository).save(any(CatalogAuditRecord.class));
    }

    @Test
    void omiteEventoRepetido() {
        UUID eventId = UUID.randomUUID();
        when(repository.existsById(eventId)).thenReturn(true);

        consumers.consume(evento(eventId, "PRODUCTO_CREADO"));

        verify(repository, never()).save(any());
    }

    @Test
    void rechazaTipoInvalidoParaQueVayaALaDlq() {
        assertThatThrownBy(() -> consumers.consume(evento(UUID.randomUUID(), "PRODUCTO_INVENTADO")))
                .isInstanceOf(IllegalArgumentException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void rechazaJsonMalformadoParaQueVayaALaDlq() {
        assertThatThrownBy(() -> consumers.consume("no es json"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
