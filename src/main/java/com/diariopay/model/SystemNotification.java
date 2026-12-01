package com.diariopay.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

/**
 * Notificación de difusión (broadcast) que el admin envía desde /admin a
 * TODAS las cuentas (todos los Users), para avisar novedades, mantenimientos,
 * actualizaciones, etc. Aparece en la misma campanita del dashboard, junto a
 * las notificaciones de comprobantes de pago.
 *
 * El estado "leído" es por usuario: en vez de una colección aparte, se guarda
 * simplemente el set de userId que ya la vieron (leidoPor). Con el volumen de
 * cuentas de esta app, es más simple y suficientemente eficiente.
 */
@Data
@Document(collection = "system_notifications")
public class SystemNotification {
    @Id
    private String id;

    private String titulo;
    private String mensaje;

    private String creadoPor;   // username del admin que la envió
    private LocalDateTime fecha = LocalDateTime.now();

    private Set<String> leidoPor = new HashSet<>(); // ids de User que ya la marcaron como leída

    public boolean isLeidoPor(String userId) {
        return leidoPor != null && leidoPor.contains(userId);
    }
}