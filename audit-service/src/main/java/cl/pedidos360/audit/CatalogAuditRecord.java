package cl.pedidos360.audit;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Cambio de producto recibido desde RabbitMQ (cola pedidos360.catalog.audit.queue). */
@Entity
@Table(name = "catalog_audit_events")
class CatalogAuditRecord {
    @Id
    UUID eventId;
    String productId;
    String eventType;
    String productName;
    BigDecimal price;
    String userId;
    Instant occurredAt;
    Instant receivedAt;

    protected CatalogAuditRecord() {}

    CatalogAuditRecord(UUID eventId, String productId, String eventType, String productName,
                       BigDecimal price, String userId, Instant occurredAt) {
        this.eventId = eventId;
        this.productId = productId;
        this.eventType = eventType;
        this.productName = productName;
        this.price = price;
        this.userId = userId;
        this.occurredAt = occurredAt;
        this.receivedAt = Instant.now();
    }
}
