package cl.pedidos360.report;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cl.pedidos360.common.config.ApiSecurityConfiguration;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Prueba el cálculo de KPIs a partir de los eventos consumidos desde Kafka. */
@WebMvcTest(ReportController.class)
@Import(ApiSecurityConfiguration.class)
@TestPropertySource(properties = {
        "ENTRA_ISSUER=https://login.microsoftonline.com/test/v2.0",
        "ENTRA_JWKS_URI=https://login.microsoftonline.com/test/discovery/v2.0/keys",
        "ENTRA_AUDIENCE=test-api"
})
class ReportControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean ReportEventRepository reports;

    @Test
    void calculaResumenYLeadTime() throws Exception {
        Instant creado = Instant.parse("2026-12-07T10:00:00Z");
        when(reports.findAllByOrderByOccurredAtAsc()).thenReturn(List.of(
                new ReportEvent(UUID.randomUUID(), "p1", "PEDIDO_CREADO", "CREADO", "c1", new BigDecimal("3000"), creado),
                new ReportEvent(UUID.randomUUID(), "p2", "PEDIDO_CREADO", "CREADO", "c1", new BigDecimal("2000"), creado),
                new ReportEvent(UUID.randomUUID(), "p1", "PEDIDO_ENTREGADO", "ENTREGADO", "c1", new BigDecimal("3000"),
                        creado.plusSeconds(600))));
        when(reports.countByEventType("PEDIDO_CREADO")).thenReturn(2L);
        when(reports.countByEventType("PEDIDO_ENTREGADO")).thenReturn(1L);
        when(reports.countByEventType("PEDIDO_CANCELADO")).thenReturn(0L);

        mvc.perform(get("/api/reports/summary")
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_access_as_user"),
                                new SimpleGrantedAuthority("ROLE_Admin"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalPedidos").value(2))
                .andExpect(jsonPath("$.entregados").value(1))
                .andExpect(jsonPath("$.ventasCreadas").value(5000))
                .andExpect(jsonPath("$.leadTimePromedioSeg").value(600.0));
    }

    @Test
    void clienteNoVeReportes() throws Exception {
        mvc.perform(get("/api/reports/summary")
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_access_as_user"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void trabajadorNoVeReportes() throws Exception {
        mvc.perform(get("/api/reports/summary")
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_access_as_user"),
                                new SimpleGrantedAuthority("ROLE_Trabajador"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void sinTokenResponde401() throws Exception {
        mvc.perform(get("/api/reports/summary")).andExpect(status().isUnauthorized());
    }
}
