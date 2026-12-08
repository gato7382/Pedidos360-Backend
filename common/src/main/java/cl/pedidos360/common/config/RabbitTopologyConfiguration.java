package cl.pedidos360.common.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Qualifier;

@Configuration
public class RabbitTopologyConfiguration {
    public static final String EVENTS_EXCHANGE = "pedidos360.events";
    public static final String DEAD_EXCHANGE = "pedidos360.dlx";
    public static final String AUDIT_QUEUE = "pedidos360.audit.queue";
    public static final String AUDIT_DLQ = "pedidos360.audit.dlq";
    public static final String ORDER_ROUTING_KEY = "pedido.event";
    public static final String DEAD_ROUTING_KEY = "pedido.dead";

    // Flujo 2: catalog-service (productor) -> audit-service (consumidor)
    public static final String CATALOG_EXCHANGE = "pedidos360.catalog";
    public static final String CATALOG_AUDIT_QUEUE = "pedidos360.catalog.audit.queue";
    public static final String CATALOG_DLQ = "pedidos360.catalog.dlq";
    /** Patrón del exchange topic: recibe producto.creado, producto.actualizado y producto.eliminado. */
    public static final String CATALOG_BINDING_PATTERN = "producto.*";
    public static final String CATALOG_DEAD_ROUTING_KEY = "producto.dead";

    @Bean
    DirectExchange pedidosEventsExchange() {
        return new DirectExchange(EVENTS_EXCHANGE, true, false);
    }

    @Bean
    DirectExchange pedidosDeadLetterExchange() {
        return new DirectExchange(DEAD_EXCHANGE, true, false);
    }

    @Bean
    Queue auditQueue() {
        return QueueBuilder.durable(AUDIT_QUEUE)
                .quorum()
                .deadLetterExchange(DEAD_EXCHANGE)
                .deadLetterRoutingKey(DEAD_ROUTING_KEY)
                .build();
    }

    @Bean
    Queue auditDeadLetterQueue() {
        return QueueBuilder.durable(AUDIT_DLQ).quorum().build();
    }

    @Bean
    Binding auditBinding(@Qualifier("auditQueue") Queue auditQueue,
                         @Qualifier("pedidosEventsExchange") DirectExchange pedidosEventsExchange) {
        return BindingBuilder.bind(auditQueue).to(pedidosEventsExchange).with(ORDER_ROUTING_KEY);
    }

    @Bean
    Binding auditDeadLetterBinding(@Qualifier("auditDeadLetterQueue") Queue auditDeadLetterQueue,
                                   @Qualifier("pedidosDeadLetterExchange") DirectExchange pedidosDeadLetterExchange) {
        return BindingBuilder.bind(auditDeadLetterQueue).to(pedidosDeadLetterExchange).with(DEAD_ROUTING_KEY);
    }

    // ---- Flujo de catálogo ----

    /** Exchange topic: enruta por patrón de routing key (producto.*). */
    @Bean
    TopicExchange catalogExchange() {
        return new TopicExchange(CATALOG_EXCHANGE, true, false);
    }

    /** Cola quorum (replicada en los 3 nodos); si el consumidor falla, el mensaje va al DLX. */
    @Bean
    Queue catalogAuditQueue() {
        return QueueBuilder.durable(CATALOG_AUDIT_QUEUE)
                .quorum()
                .deadLetterExchange(DEAD_EXCHANGE)
                .deadLetterRoutingKey(CATALOG_DEAD_ROUTING_KEY)
                .build();
    }

    @Bean
    Queue catalogDeadLetterQueue() {
        return QueueBuilder.durable(CATALOG_DLQ).quorum().build();
    }

    @Bean
    Binding catalogAuditBinding(@Qualifier("catalogAuditQueue") Queue catalogAuditQueue,
                                @Qualifier("catalogExchange") TopicExchange catalogExchange) {
        return BindingBuilder.bind(catalogAuditQueue).to(catalogExchange).with(CATALOG_BINDING_PATTERN);
    }

    @Bean
    Binding catalogDeadLetterBinding(@Qualifier("catalogDeadLetterQueue") Queue catalogDeadLetterQueue,
                                     @Qualifier("pedidosDeadLetterExchange") DirectExchange pedidosDeadLetterExchange) {
        return BindingBuilder.bind(catalogDeadLetterQueue).to(pedidosDeadLetterExchange).with(CATALOG_DEAD_ROUTING_KEY);
    }
}
