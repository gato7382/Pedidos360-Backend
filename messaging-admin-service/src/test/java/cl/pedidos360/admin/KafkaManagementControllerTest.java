package cl.pedidos360.admin;

import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cl.pedidos360.common.config.ApiSecurityConfiguration;
import java.util.List;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.DeleteTopicsResult;
import org.apache.kafka.clients.admin.DescribeTopicsResult;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.TopicPartitionInfo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Prueba el administrador de Kafka con un AdminClient simulado. */
@WebMvcTest(KafkaManagementController.class)
@Import(ApiSecurityConfiguration.class)
@TestPropertySource(properties = {
        "ENTRA_ISSUER=https://login.microsoftonline.com/test/v2.0",
        "ENTRA_JWKS_URI=https://login.microsoftonline.com/test/discovery/v2.0/keys",
        "ENTRA_AUDIENCE=test-api"
})
class KafkaManagementControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean AdminClient admin;

    private static RequestPostProcessor administrador() {
        return jwt().authorities(new SimpleGrantedAuthority("SCOPE_access_as_user"),
                new SimpleGrantedAuthority("ROLE_Admin"));
    }

    @Test
    void eliminaTopico() throws Exception {
        DeleteTopicsResult result = mock(DeleteTopicsResult.class);
        when(result.all()).thenReturn(KafkaFuture.completedFuture(null));
        when(admin.deleteTopics(List.of("topico.prueba"))).thenReturn(result);

        mvc.perform(delete("/api/admin/kafka/topics/{name}", "topico.prueba").with(administrador()))
                .andExpect(status().isNoContent());
        verify(admin).deleteTopics(List.of("topico.prueba"));
    }

    @Test
    void rechazaNombreDeTopicoInvalido() throws Exception {
        mvc.perform(delete("/api/admin/kafka/topics/{name}", "nombre inválido!").with(administrador()))
                .andExpect(status().isBadRequest());
        verify(admin, never()).deleteTopics(anyCollection());
    }

    @Test
    void noPermiteReducirParticiones() throws Exception {
        TopicPartitionInfo particion = new TopicPartitionInfo(0, null, List.of(), List.of());
        TopicDescription descripcion = new TopicDescription("pedidos.eventos", false,
                List.of(particion, particion, particion));
        DescribeTopicsResult describe = mock(DescribeTopicsResult.class);
        when(describe.allTopicNames()).thenReturn(
                KafkaFuture.completedFuture(java.util.Map.of("pedidos.eventos", descripcion)));
        when(admin.describeTopics(List.of("pedidos.eventos"))).thenReturn(describe);

        mvc.perform(put("/api/admin/kafka/topics/{name}", "pedidos.eventos").with(administrador())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"partitions\":1,\"retentionMs\":604800000,\"cleanupPolicy\":\"delete\"}"))
                .andExpect(status().isBadRequest());
        verify(admin, never()).incrementalAlterConfigs(anyMap());
    }

    @Test
    void usuarioSinRolAdminResponde403() throws Exception {
        mvc.perform(delete("/api/admin/kafka/topics/{name}", "topico.prueba")
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_access_as_user"))))
                .andExpect(status().isForbidden());
    }
}
