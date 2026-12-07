package cl.pedidos360.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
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

/**
 * Prueba la creación de pedidos y la máquina de estados.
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

    @Autowired MockMvc mvc;
    @MockitoBean OrderRepository orders;
    @MockitoBean OutboxRepository outbox;
    @MockitoBean CatalogClient catalog;

    private OrderEntity pedidoCreado() {
        return new OrderEntity("cliente-1", "WEB", "Santiago", "S1",
                List.of(new OrderItemEntity("p1", "Café", "Bebidas", 2, new BigDecimal("1500"))),
                new BigDecimal("3000"));
    }

    @Test
    void creaPedidoCalculaTotalYGeneraEvento() throws Exception {
        UUID productId = UUID.randomUUID();
        when(catalog.getProduct(eq(productId), any())).thenReturn(
                new CatalogClient.ProductView(productId, "Café", "Bebidas", new BigDecimal("1500"), true));
        when(orders.save(any(OrderEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

        mvc.perform(post("/api/orders")
                        .with(jwt().authorities(SCOPE).jwt(token -> token.claim("oid", "usuario-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerId":"cliente-1","actorUserId":"usuario-1","channel":"WEB",
                                 "commune":"Santiago","branchId":"S1",
                                 "items":[{"productId":"%s","quantity":3}]}
                                """.formatted(productId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("CREADO"))
                .andExpect(jsonPath("$.total").value(4500));

        ArgumentCaptor<OutboxEntry> evento = ArgumentCaptor.forClass(OutboxEntry.class);
        verify(outbox).save(evento.capture());
        assertThat(evento.getValue().getPayload()).contains("PEDIDO_CREADO");
    }

    @Test
    void permiteTransicionValida() throws Exception {
        OrderEntity pedido = pedidoCreado();
        when(orders.findById(pedido.getId())).thenReturn(Optional.of(pedido));
        when(orders.save(any(OrderEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

        mvc.perform(patch("/api/orders/{id}/state", pedido.getId())
                        .with(jwt().authorities(SCOPE).jwt(token -> token.claim("oid", "usuario-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"state":"aceptado","actorUserId":"usuario-1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("ACEPTADO"));
        verify(outbox).save(any(OutboxEntry.class));
    }

    @Test
    void rechazaSaltarseEstados() throws Exception {
        OrderEntity pedido = pedidoCreado();
        when(orders.findById(pedido.getId())).thenReturn(Optional.of(pedido));

        mvc.perform(patch("/api/orders/{id}/state", pedido.getId())
                        .with(jwt().authorities(SCOPE).jwt(token -> token.claim("oid", "usuario-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"state":"ENTREGADO","actorUserId":"usuario-1"}
                                """))
                .andExpect(status().isBadRequest());
        verify(outbox, never()).save(any());
    }

    @Test
    void sinTokenResponde401() throws Exception {
        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }
}
