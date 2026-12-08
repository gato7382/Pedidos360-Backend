package cl.pedidos360.common.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Evento que catalog-service publica en RabbitMQ cada vez que cambia un producto.
 * Viaja como JSON por el exchange pedidos360.catalog hasta la cola de auditoría.
 */
public record ProductoEvent(
        UUID eventId,
        String tipo,
        Instant fecha,
        String productoId,
        String nombre,
        String categoria,
        BigDecimal precio,
        String usuarioId) {

    public static final String CREADO = "PRODUCTO_CREADO";
    public static final String ACTUALIZADO = "PRODUCTO_ACTUALIZADO";
    public static final String ELIMINADO = "PRODUCTO_ELIMINADO";
    private static final Set<String> TYPES = Set.of(CREADO, ACTUALIZADO, ELIMINADO);

    /** Routing key del mensaje: producto.creado, producto.actualizado o producto.eliminado. */
    public String routingKey() {
        return "producto." + tipo.substring("PRODUCTO_".length()).toLowerCase();
    }

    /** Lanza IllegalArgumentException si el mensaje no se puede procesar (el consumidor lo manda a la DLQ). */
    public static void validate(ProductoEvent event) {
        if (event == null) throw new IllegalArgumentException("El evento de producto está vacío.");
        if (event.eventId() == null) throw new IllegalArgumentException("eventId es obligatorio.");
        if (event.tipo() == null || !TYPES.contains(event.tipo())) throw new IllegalArgumentException("tipo de evento de producto no reconocido.");
        if (event.productoId() == null || event.productoId().isBlank()) throw new IllegalArgumentException("productoId es obligatorio.");
        if (event.fecha() == null) throw new IllegalArgumentException("fecha es obligatoria.");
    }
}
