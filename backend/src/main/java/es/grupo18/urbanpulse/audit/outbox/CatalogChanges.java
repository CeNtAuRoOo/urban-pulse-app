package es.grupo18.urbanpulse.audit.outbox;

import java.util.HashMap;
import java.util.Map;

/** Indica qué campos normalizados cambiaron sin transportar el contenido libre del catálogo. */
public final class CatalogChanges {
    private CatalogChanges() { }

    public static Map<String, String> details(boolean previousActive, boolean active,
            boolean nameChanged, boolean codeChanged, boolean descriptionChanged) {
        var details = new HashMap<String, String>();
        details.put("previousActive", Boolean.toString(previousActive));
        details.put("active", Boolean.toString(active));
        if (nameChanged) details.put("nameChanged", "true");
        if (codeChanged) details.put("codeChanged", "true");
        if (descriptionChanged) details.put("descriptionChanged", "true");
        return details;
    }
}
