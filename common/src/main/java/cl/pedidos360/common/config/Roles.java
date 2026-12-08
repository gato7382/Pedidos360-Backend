package cl.pedidos360.common.config;

import org.springframework.security.core.Authentication;

/**
 * Roles de aplicación definidos en Microsoft Entra ID (App registration → App roles).
 * Llegan en el claim "roles" del token y Spring los convierte en ROLE_Admin / ROLE_Trabajador.
 * Un usuario sin rol asignado es un Cliente.
 *
 * Cliente:    ve el catálogo, crea pedidos, ve solo los suyos y puede cancelarlos mientras estén en CREADO.
 * Trabajador: además ve todos los pedidos, cambia sus estados y administra el catálogo.
 * Admin:      además consulta auditoría y reportes y administra RabbitMQ y Kafka.
 */
public final class Roles {
    public static final String ADMIN = "Admin";
    public static final String TRABAJADOR = "Trabajador";

    public static final String ROLE_ADMIN = "ROLE_" + ADMIN;
    public static final String ROLE_TRABAJADOR = "ROLE_" + TRABAJADOR;

    private Roles() {}

    /** true si la sesión es de un Trabajador o un Admin (personal interno). */
    public static boolean isStaff(Authentication authentication) {
        return has(authentication, ROLE_ADMIN) || has(authentication, ROLE_TRABAJADOR);
    }

    /** Rol que se guarda en los eventos de pedido como actor del cambio. */
    public static String eventRole(Authentication authentication) {
        if (has(authentication, ROLE_ADMIN)) return "ADMIN";
        if (has(authentication, ROLE_TRABAJADOR)) return "TRABAJADOR";
        return "CLIENTE";
    }

    private static boolean has(Authentication authentication, String authority) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(granted -> granted.getAuthority().equals(authority));
    }
}
