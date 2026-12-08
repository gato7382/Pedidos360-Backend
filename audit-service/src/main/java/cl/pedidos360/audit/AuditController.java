package cl.pedidos360.audit;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/audit")
class AuditController {
    private final AuditRepository audit;
    private final RabbitAuditRepository rabbitAudit;
    private final CatalogAuditRepository catalogAudit;

    AuditController(AuditRepository audit, RabbitAuditRepository rabbitAudit,
                    CatalogAuditRepository catalogAudit) {
        this.audit = audit;
        this.rabbitAudit = rabbitAudit;
        this.catalogAudit = catalogAudit;
    }

    @GetMapping("/events")
    List<AuditView> list(@RequestParam(required = false) String pedidoId) {
        List<AuditRecord> rows = pedidoId == null
                ? audit.findTop200ByOrderByOccurredAtDesc()
                : audit.findByOrderIdOrderByOccurredAtAsc(pedidoId);
        return rows.stream().map(AuditView::from).toList();
    }

    @GetMapping("/rabbit-events")
    List<RabbitAuditView> listRabbitEvents() {
        return rabbitAudit.findTop100ByOrderByReceivedAtDesc().stream()
                .map(row -> new RabbitAuditView(row.eventId, row.orderId, row.eventType, row.receivedAt)).toList();
    }

    @GetMapping("/catalog-events")
    List<CatalogAuditView> listCatalogEvents() {
        return catalogAudit.findTop100ByOrderByReceivedAtDesc().stream()
                .map(row -> new CatalogAuditView(row.eventId, row.productId, row.eventType, row.productName,
                        row.price, row.userId, row.occurredAt, row.receivedAt)).toList();
    }

    record AuditView(UUID eventId, String pedidoId, String clienteId, String tipo,
                     String estadoAnterior, String estadoNuevo, Instant fecha) {
        static AuditView from(AuditRecord row) {
            return new AuditView(row.eventId, row.orderId, row.customerId, row.eventType,
                    row.previousState, row.newState, row.occurredAt);
        }
    }

    record RabbitAuditView(UUID eventId, String pedidoId, String tipo, Instant recibidaEn) {}
    record CatalogAuditView(UUID eventId, String productoId, String tipo, String nombre,
                            java.math.BigDecimal precio, String usuarioId, Instant fecha, Instant recibidaEn) {}
}
