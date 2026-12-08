package cl.pedidos360.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cl.pedidos360.common.config.ApiSecurityConfiguration;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Prueba la creación de pedidos, la máquina de estados y los permisos por rol:
 * el cliente solo ve y cancela sus pedidos; el Trabajador/Admin gestiona todos.
 * Cada cambio debe dejar un evento en la tabla outbox, que luego
 * EventOutboxPublisher envía a Kafka y RabbitMQ.
 */
@WebMvcTest(OrdersController.class)
@Import(ApiSecurityConfiguration.class)
@TestPropertySource(properties = {
        "ENTRA_ISSUER=https://login.microsoftonline.com/test/v2.0",
        "ENTRA_JWKS_URI=https://login.microsoftonline.com/test/discovery/v2.0/keys",
        "ENTRA_AUDIENCE=test-api"
})
class OrdersControllerTest {
    private static final SimpleGrantedAuthority SCOPE = new SimpleGrantedAuthority("SCOPE_access_as_user");
    private static final SimpleGrantedAuthority TRABAJADOR = new SimpleGrantedAuthority("ROLE_Trabajador");

    @Autowired MockMvc mvc;
    @MockitoBean OrderRepository orders;
    @MockitoBean OutboxRepository outbox;
    @MockitoBean CatalogClient catalog;

    /** Cliente sin rol, identificado por el claim oid de Entra ID. */
    private static RequestPostProcessor cliente(String oid) {
        return jwt().authorities(SCOPE).jwt(token -> token.claim("oid", oid));
    }

    private static RequestPostProcessor trabajador() {
        return jwt().authorities(SCOPE, TRABAJADOR).jwt(token -> token.claim("oid", "trabajador-1"));
    }

    private OrderEntity pedidoDe(String customerId) {
        return new OrderEntity(customerId, "WEB", "Santiago", "S1",
                List.of(new OrderItemEntity("p1", "Café", "Bebidas", 2, new BigDecimal("1500"))),
                new BigDecimal("3000"));
    }

    private void guardarDevuelveElMismo() {
        when(orders.save(any(OrderEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static String cambioDeEstado(String state) {
        return """
                {"state":"%s","actorUserId":"x"}
                """.formatted(state);
    }

    @Test
    void creaPedidoCalculaTotalYGeneraEvento() throws Exception {
        UUID productId = UUID.randomUUID();
        when(catalog.getProduct(eq(productId), any())).thenReturn(
                new CatalogClient.ProductView(productId, "Café", "Bebidas", new BigDecimal("1500"), true));
        guardarDevuelveElMismo();

        mvc.perform(post("/api/orders").with(cliente("usuario-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerId":"otro-cliente","actorUserId":"usuario-1","channel":"WEB",
                                 "commune":"Santiago","branchId":"S1",
                                 "items":[{"productId":"%s","quantity":3}]}
                                """.formatted(productId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("CREADO"))
                .andExpect(jsonPath("$.total").value(4500))
                // El cliente no puede comprar a nombre de otro: se usa el oid del token.
                .andExpect(jsonPath("$.customerId").value("usuario-1"));

        ArgumentCaptor<OutboxEntry> evento = ArgumentCaptor.forClass(OutboxEntry.class);
        verify(outbox).save(evento.capture());
        assertThat(evento.getValue().getPayload()).contains("PEDIDO_CREADO").contains("\"rol\":\"CLIENTE\"");
    }

    @Test
    void clienteSoloListaSusPedidos() throws Exception {
        when(orders.findAllByCustomerIdOrderByCreatedAtDesc("usuario-1")).thenReturn(List.of(pedidoDe("usuario-1")));

        mvc.perform(get("/api/orders").with(cliente("usuario-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        verify(orders, never()).findAllByOrderByCreatedAtDesc();
    }

    @Test
    void trabajadorListaTodosLosPedidos() throws Exception {
        when(orders.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(pedidoDe("a"), pedidoDe("b")));

        mvc.perform(get("/api/orders").with(trabajador()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void clienteNoVePedidoAjeno() throws Exception {
        OrderEntity ajeno = pedidoDe("otro-cliente");
        when(orders.findById(ajeno.getId())).thenReturn(Optional.of(ajeno));

        mvc.perform(get("/api/orders/{id}", ajeno.getId()).with(cliente("usuario-1")))
                .andExpect(status().isForbidden());
    }

    @Test
    void trabajadorAceptaPedido() throws Exception {
        OrderEntity pedido = pedidoDe("usuario-1");
        when(orders.findById(pedido.getId())).thenReturn(Optional.of(pedido));
        guardarDevuelveElMismo();

        mvc.perform(patch("/api/orders/{id}/state", pedido.getId()).with(trabajador())
                        .contentType(MediaType.APPLICATION_JSON).content(cambioDeEstado("aceptado")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("ACEPTADO"));

        ArgumentCaptor<OutboxEntry> evento = ArgumentCaptor.forClass(OutboxEntry.class);
        verify(outbox).save(evento.capture());
        assertThat(evento.getValue().getPayload()).contains("\"rol\":\"TRABAJADOR\"");
    }

    @Test
    void trabajadorNoPuedeSaltarseEstados() throws Exception {
        OrderEntity pedido = pedidoDe("usuario-1");
        when(orders.findById(pedido.getId())).thenReturn(Optional.of(pedido));

        mvc.perform(patch("/api/orders/{id}/state", pedido.getId()).with(trabajador())
                        .contentType(MediaType.APPLICATION_JSON).content(cambioDeEstado("ENTREGADO")))
                .andExpect(status().isBadRequest());
        verify(outbox, never()).save(any());
    }

    @Test
    void clienteCancelaSuPedidoCreado() throws Exception {
        OrderEntity pedido = pedidoDe("usuario-1");
        when(orders.findById(pedido.getId())).thenReturn(Optional.of(pedido));
        guardarDevuelveElMismo();

        mvc.perform(patch("/api/orders/{id}/state", pedido.getId()).with(cliente("usuario-1"))
                        .contentType(MediaType.APPLICATION_JSON).content(cambioDeEstado("CANCELADO")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("CANCELADO"));
    }

    @Test
    void clienteNoPuedeAceptarPedido() throws Exception {
        OrderEntity pedido = pedidoDe("usuario-1");
        when(orders.findById(pedido.getId())).thenReturn(Optional.of(pedido));

        mvc.perform(patch("/api/orders/{id}/state", pedido.getId()).with(cliente("usuario-1"))
                        .contentType(MediaType.APPLICATION_JSON).content(cambioDeEstado("ACEPTADO")))
                .andExpect(status().isForbidden());
        verify(outbox, never()).save(any());
    }

    @Test
    void clienteNoPuedeCancelarPedidoAjeno() throws Exception {
        OrderEntity ajeno = pedidoDe("otro-cliente");
        when(orders.findById(ajeno.getId())).thenReturn(Optional.of(ajeno));

        mvc.perform(patch("/api/orders/{id}/state", ajeno.getId()).with(cliente("usuario-1"))
                        .contentType(MediaType.APPLICATION_JSON).content(cambioDeEstado("CANCELADO")))
                .andExpect(status().isForbidden());
        verify(outbox, never()).save(any());
    }

    @Test
    void sinTokenResponde401() throws Exception {
        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }
}
