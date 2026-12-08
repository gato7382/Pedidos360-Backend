package cl.pedidos360.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import cl.pedidos360.common.config.RabbitTopologyConfiguration;
import cl.pedidos360.common.events.ProductoEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

/** Prueba el productor RabbitMQ de catalog-service con un RabbitTemplate simulado. */
class CatalogEventPublisherTest {

    @Test
    void publicaEnExchangeDeCatalogoConRoutingKeyDelTipo() {
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        // Simula el ack de RabbitMQ (publisher confirm).
        doAnswer(invocation -> {
            CorrelationData data = invocation.getArgument(3);
            data.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class), any(CorrelationData.class));

        ProductoEvent event = new ProductoEvent(UUID.randomUUID(), ProductoEvent.ACTUALIZADO, Instant.now(),
                "p1", "Café", "Bebidas", new BigDecimal("4990"), "usuario-1");
        new CatalogEventPublisher(rabbit, new ObjectMapper().findAndRegisterModules()).publish(event);

        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(rabbit).convertAndSend(eq(RabbitTopologyConfiguration.CATALOG_EXCHANGE),
                eq("producto.actualizado"), body.capture(), any(CorrelationData.class));
        assertThat((String) body.getValue()).contains("PRODUCTO_ACTUALIZADO").contains("\"productoId\":\"p1\"");
    }
}
