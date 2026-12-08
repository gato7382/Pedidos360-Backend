package cl.pedidos360.catalog;

import cl.pedidos360.common.events.ProductoEvent;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/products")
class ProductController {
    private final ProductRepository products;
    private final ApplicationEventPublisher events;

    ProductController(ProductRepository products, ApplicationEventPublisher events) {
        this.products = products;
        this.events = events;
    }

    @GetMapping
    List<ProductView> list() {
        return products.findAllByActiveTrueOrderByNameAsc().stream().map(ProductView::from).toList();
    }

    @GetMapping("/{id}")
    ProductView get(@PathVariable UUID id) {
        return ProductView.from(findActive(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    ProductView create(@Valid @RequestBody ProductRequest request, @AuthenticationPrincipal Jwt jwt) {
        Product saved = products.save(new Product(request.name(), request.category(),
                request.description(), request.price()));
        notify(ProductoEvent.CREADO, saved, jwt);
        return ProductView.from(saved);
    }

    @PutMapping("/{id}")
    @Transactional
    ProductView update(@PathVariable UUID id, @Valid @RequestBody ProductRequest request,
                       @AuthenticationPrincipal Jwt jwt) {
        Product product = findActive(id);
        product.update(request.name(), request.category(), request.description(), request.price());
        Product saved = products.save(product);
        notify(ProductoEvent.ACTUALIZADO, saved, jwt);
        return ProductView.from(saved);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void delete(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        Product product = findActive(id);
        product.deactivate();
        notify(ProductoEvent.ELIMINADO, product, jwt);
    }

    /** Publica el evento dentro de la transacción; CatalogEventPublisher lo envía a RabbitMQ tras el commit. */
    private void notify(String tipo, Product product, Jwt jwt) {
        String userId = jwt == null ? null
                : jwt.getClaimAsString("oid") != null ? jwt.getClaimAsString("oid") : jwt.getSubject();
        events.publishEvent(new ProductoEvent(UUID.randomUUID(), tipo, Instant.now(),
                product.getId().toString(), product.getName(), product.getCategory(),
                product.getPrice(), userId));
    }

    private Product findActive(UUID id) {
        return products.findByIdAndActiveTrue(id)
                .orElseThrow(() -> new IllegalArgumentException("Producto no encontrado: " + id));
    }

    record ProductRequest(
            @NotBlank String name,
            @NotBlank String category,
            String description,
            @NotNull @DecimalMin("0.01") BigDecimal price) {}

    record ProductView(
            UUID id, String name, String category, String description,
            BigDecimal price, Instant createdAt, boolean active) {
        static ProductView from(Product product) {
            return new ProductView(product.getId(), product.getName(), product.getCategory(),
                    product.getDescription(), product.getPrice(), product.getCreatedAt(), product.isActive());
        }
    }
}
