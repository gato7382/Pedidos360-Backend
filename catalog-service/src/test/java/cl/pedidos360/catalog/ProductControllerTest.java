package cl.pedidos360.catalog;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cl.pedidos360.common.config.ApiSecurityConfiguration;
import cl.pedidos360.common.events.ProductoEvent;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Prueba la API de productos con la configuración de seguridad real.
 * El JWT se simula con jwt(); la base de datos se reemplaza por un mock del repositorio.
 */
@WebMvcTest(ProductController.class)
@RecordApplicationEvents
@Import(ApiSecurityConfiguration.class)
@TestPropertySource(properties = {
        "ENTRA_ISSUER=https://login.microsoftonline.com/test/v2.0",
        "ENTRA_JWKS_URI=https://login.microsoftonline.com/test/discovery/v2.0/keys",
        "ENTRA_AUDIENCE=test-api"
})
class ProductControllerTest {
    private static final SimpleGrantedAuthority SCOPE = new SimpleGrantedAuthority("SCOPE_access_as_user");
    private static final SimpleGrantedAuthority ADMIN = new SimpleGrantedAuthority("ROLE_Admin");

    @Autowired MockMvc mvc;
    @MockitoBean ProductRepository products;
    @Autowired ApplicationEvents events;

    @Test
    void sinTokenResponde401() throws Exception {
        mvc.perform(get("/api/products")).andExpect(status().isUnauthorized());
    }

    @Test
    void tokenSinScopeResponde403() throws Exception {
        mvc.perform(get("/api/products").with(jwt())).andExpect(status().isForbidden());
    }

    @Test
    void listaProductosActivos() throws Exception {
        when(products.findAllByActiveTrueOrderByNameAsc()).thenReturn(List.of(
                new Product("Café", "Bebidas", "Grano tostado", new BigDecimal("4990"))));

        mvc.perform(get("/api/products").with(jwt().authorities(SCOPE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Café"))
                .andExpect(jsonPath("$[0].active").value(true));
    }

    @Test
    void creaProducto() throws Exception {
        when(products.save(any(Product.class))).thenAnswer(invocation -> invocation.getArgument(0));

        mvc.perform(post("/api/products").with(jwt().authorities(SCOPE, ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Té","category":"Bebidas","description":"Verde","price":2500}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.price").value(2500));

        // El controlador anuncia el cambio; CatalogEventPublisher lo envía a RabbitMQ tras el commit.
        org.assertj.core.api.Assertions.assertThat(events.stream(ProductoEvent.class))
                .singleElement()
                .satisfies(event -> org.assertj.core.api.Assertions.assertThat(event.tipo())
                        .isEqualTo(ProductoEvent.CREADO));
    }

    @Test
    void clienteNoPuedeCrearProducto() throws Exception {
        mvc.perform(post("/api/products").with(jwt().authorities(SCOPE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Té","category":"Bebidas","price":2500}
                                """))
                .andExpect(status().isForbidden());
        verify(products, never()).save(any());
    }

    @Test
    void trabajadorEliminaProducto() throws Exception {
        Product cafe = new Product("Café", "Bebidas", "Grano tostado", new BigDecimal("4990"));
        when(products.findByIdAndActiveTrue(cafe.getId())).thenReturn(Optional.of(cafe));

        mvc.perform(delete("/api/products/{id}", cafe.getId())
                        .with(jwt().authorities(SCOPE, new SimpleGrantedAuthority("ROLE_Trabajador"))))
                .andExpect(status().isNoContent());
        // Borrado lógico: el producto queda inactivo, no se elimina la fila.
        org.assertj.core.api.Assertions.assertThat(cafe.isActive()).isFalse();
    }

    @Test
    void rechazaPrecioCero() throws Exception {
        mvc.perform(post("/api/products").with(jwt().authorities(SCOPE, ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Té","category":"Bebidas","price":0}
                                """))
                .andExpect(status().isBadRequest());
        verify(products, never()).save(any());
    }

    @Test
    void productoInexistenteResponde404() throws Exception {
        UUID id = UUID.randomUUID();
        when(products.findByIdAndActiveTrue(id)).thenReturn(Optional.empty());

        mvc.perform(get("/api/products/{id}", id).with(jwt().authorities(SCOPE)))
                .andExpect(status().isNotFound());
    }
}
