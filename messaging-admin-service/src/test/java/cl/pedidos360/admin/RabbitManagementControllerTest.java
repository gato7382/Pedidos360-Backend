package cl.pedidos360.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cl.pedidos360.common.config.ApiSecurityConfiguration;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Exchange;
import org.springframework.amqp.core.FanoutExchange;
import org.springframework.amqp.core.Queue;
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
 * Prueba el administrador de RabbitMQ: crear/eliminar colas, exchanges y bindings.
 * AmqpAdmin se reemplaza por un mock, así no hace falta un RabbitMQ real.
 */
@WebMvcTest(RabbitManagementController.class)
@Import(ApiSecurityConfiguration.class)
@TestPropertySource(properties = {
        "ENTRA_ISSUER=https://login.microsoftonline.com/test/v2.0",
        "ENTRA_JWKS_URI=https://login.microsoftonline.com/test/discovery/v2.0/keys",
        "ENTRA_AUDIENCE=test-api"
})
class RabbitManagementControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean AmqpAdmin admin;
    @MockitoBean RabbitManagementApi managementApi;

    private static RequestPostProcessor administrador() {
        return jwt().authorities(new SimpleGrantedAuthority("SCOPE_access_as_user"),
                new SimpleGrantedAuthority("ROLE_Admin"));
    }

    @Test
    void usuarioSinRolAdminResponde403() throws Exception {
        mvc.perform(post("/api/admin/rabbit/queues")
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_access_as_user")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"cola.prueba\",\"durable\":true}"))
                .andExpect(status().isForbidden());
        verify(admin, never()).declareQueue(any());
    }

    @Test
    void creaCola() throws Exception {
        mvc.perform(post("/api/admin/rabbit/queues").with(administrador())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"cola.prueba\",\"durable\":true}"))
                .andExpect(status().isCreated());

        ArgumentCaptor<Queue> cola = ArgumentCaptor.forClass(Queue.class);
        verify(admin).declareQueue(cola.capture());
        assertThat(cola.getValue().getName()).isEqualTo("cola.prueba");
        assertThat(cola.getValue().isDurable()).isTrue();
    }

    @Test
    void eliminaCola() throws Exception {
        mvc.perform(delete("/api/admin/rabbit/queues/{name}", "cola.prueba").with(administrador()))
                .andExpect(status().isNoContent());
        verify(admin).deleteQueue("cola.prueba");
    }

    @Test
    void creaExchangeFanout() throws Exception {
        mvc.perform(post("/api/admin/rabbit/exchanges").with(administrador())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ex.prueba\",\"type\":\"fanout\",\"durable\":true}"))
                .andExpect(status().isCreated());

        ArgumentCaptor<Exchange> exchange = ArgumentCaptor.forClass(Exchange.class);
        verify(admin).declareExchange(exchange.capture());
        assertThat(exchange.getValue()).isInstanceOf(FanoutExchange.class);
    }

    @Test
    void rechazaTipoDeExchangeInvalido() throws Exception {
        mvc.perform(post("/api/admin/rabbit/exchanges").with(administrador())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ex.prueba\",\"type\":\"inventado\",\"durable\":true}"))
                .andExpect(status().isBadRequest());
        verify(admin, never()).declareExchange(any());
    }

    @Test
    void eliminaExchange() throws Exception {
        mvc.perform(delete("/api/admin/rabbit/exchanges/{name}", "ex.prueba").with(administrador()))
                .andExpect(status().isNoContent());
        verify(admin).deleteExchange("ex.prueba");
    }

    @Test
    void creaBinding() throws Exception {
        mvc.perform(post("/api/admin/rabbit/bindings").with(administrador())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exchange\":\"ex.prueba\",\"queue\":\"cola.prueba\",\"routingKey\":\"rk\"}"))
                .andExpect(status().isCreated());

        ArgumentCaptor<Binding> binding = ArgumentCaptor.forClass(Binding.class);
        verify(admin).declareBinding(binding.capture());
        assertThat(binding.getValue().getExchange()).isEqualTo("ex.prueba");
        assertThat(binding.getValue().getDestination()).isEqualTo("cola.prueba");
        assertThat(binding.getValue().getRoutingKey()).isEqualTo("rk");
    }

    @Test
    void rechazaNombreInvalido() throws Exception {
        mvc.perform(post("/api/admin/rabbit/queues").with(administrador())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"nombre con espacios\",\"durable\":true}"))
                .andExpect(status().isBadRequest());
    }
}
