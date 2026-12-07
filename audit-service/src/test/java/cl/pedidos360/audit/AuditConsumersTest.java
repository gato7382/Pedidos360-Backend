package cl.pedidos360.audit;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * Prueba los consumidores de audit-service sin levantar Kafka ni RabbitMQ:
 * se llama directo al método del listener con el texto del mensaje.
 * Cuando el listener lanza excepción, Spring reintenta y luego envía el
 * mensaje a la DLQ (RabbitMQ) o al DLT (Kafka).
 */
class AuditConsumersTest {
    private AuditRepository audit;
    private RabbitAuditRepository rabbitAudit;
    private KafkaTemplate<String, String> kafka;
    private AuditConsumers consumers;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        audit = mock(AuditRepository.class);
        rabbitAudit = mock(RabbitAuditRepository.class);
        kafka = mock(KafkaTemplate.class);
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        consumers = new AuditConsumers(audit, rabbitAudit, new ObjectMapper().findAndRegisterModules(), kafka);
    }

    private static String eventoValido(UUID eventId) {
        return """
                {"eventId":"%s","tipo":"PEDIDO_CREADO","version":2,"fecha":"2026-12-07T12:00:00Z",
                 "pedidoId":"pedido-1","clienteId":"cliente-1","total":3000,
                 "actor":{"usuarioId":"usuario-1","rol":"CLIENTE"},"estadoNuevo":"CREADO",
                 "items":[{"productoId":"p1","nombre":"Café","categoria":"Bebidas","cantidad":2,"precioUnitario":1500}]}
                """.formatted(eventId);
    }

    @Test
    void kafkaGuardaAuditoriaYPublicaTimeline() throws Exception {
        UUID eventId = UUID.randomUUID();
        consumers.consumeKafka(eventoValido(eventId));

        verify(audit).save(any(AuditRecord.class));
        verify(kafka).send(eq("audit.timeline"), eq("pedido-1"), anyString());
    }

    @Test
    void kafkaOmiteEventoRepetido() throws Exception {
        UUID eventId = UUID.randomUUID();
        when(audit.existsById(eventId)).thenReturn(true);

        consumers.consumeKafka(eventoValido(eventId));

        verify(audit, never()).save(any());
    }

    @Test
    void rabbitRegistraEvento() {
        consumers.consumeRabbit(eventoValido(UUID.randomUUID()));
        verify(rabbitAudit).save(any(RabbitAuditRecord.class));
    }

    @Test
    void rabbitRechazaMensajeInvalidoParaQueVayaALaDlq() {
        assertThatThrownBy(() -> consumers.consumeRabbit("{\"eventId\":null}"))
                .isInstanceOf(IllegalArgumentException.class);
        verify(rabbitAudit, never()).save(any());
    }

    @Test
    void kafkaRechazaJsonMalformadoParaQueVayaAlDlt() {
        assertThatThrownBy(() -> consumers.consumeKafka("esto no es json"))
                .isInstanceOf(IllegalArgumentException.class);
        verify(audit, never()).save(any());
    }
}
