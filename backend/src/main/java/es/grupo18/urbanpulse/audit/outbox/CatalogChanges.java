package es.grupo18.urbanpulse.audit.outbox;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Indica qué campos normalizados cambiaron sin transportar el contenido libre del catálogo. */
public final class CatalogChanges {
    private CatalogChanges() {
    }

    /**
     * Registra actividad anterior y nueva. Solo incorpora indicadores para campos modificados.
     *
     * @param previousActive     actividad antes de la modificación
     * @param active             actividad efectiva
     * @param nameChanged        indica un cambio de nombre normalizado
     * @param codeChanged        indica un cambio de código, siempre falso en las categorías
     * @param descriptionChanged indica un cambio de descripción
     * @return atributos v2 sin texto libre
     */
    public static Map<String, String> details(boolean previousActive, boolean active, boolean nameChanged,
            boolean codeChanged, boolean descriptionChanged) {
        var details = new HashMap<String, String>();
        details.put("previousActive", Boolean.toString(previousActive));
        details.put("active", Boolean.toString(active));
        if (nameChanged)
            details.put("nameChanged", "true");
        if (codeChanged)
            details.put("codeChanged", "true");
        if (descriptionChanged)
            details.put("descriptionChanged", "true");
        return details;
    }

    /**
     * Emite un solo hecho si el identificador de categoría cambió. Se llama después del flush en la transacción que
     * modificó el expediente y comparte correlación con los demás hechos.
     *
     * @param recorder productor transaccional
     * @param incident expediente reclasificado
     * @param version  versión persistida tras el cambio
     * @param previous categoría anterior, opcional
     * @param current  categoría efectiva final, opcional
     * @param actor    responsable de la operación
     * @param at       fecha efectiva de la modificación
     */
    public static void classification(AuditRecorder recorder, UUID incident, long version, UUID previous, UUID current,
            UUID actor, Instant at) {
        if (Objects.equals(previous, current))
            return;
        var details = new HashMap<String, String>();
        details.put("version", Long.toString(version));
        if (previous != null)
            details.put("previousCategoryId", previous.toString());
        if (current != null)
            details.put("categoryId", current.toString());
        recorder.record("INCIDENT_CLASSIFIED", "INCIDENT", incident, actor, null, incident, at, details);
    }
}
