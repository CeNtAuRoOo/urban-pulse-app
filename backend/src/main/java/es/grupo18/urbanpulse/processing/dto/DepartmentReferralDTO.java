package es.grupo18.urbanpulse.processing.dto;

import java.time.Instant;
import java.util.UUID;

import es.grupo18.urbanpulse.identity.dto.UserSummaryDTO;
import es.grupo18.urbanpulse.organization.dto.DepartmentSummaryDTO;
import es.grupo18.urbanpulse.processing.model.DepartmentReferral;

/**
 * Decisión de derivación consultable por personal global.
 *
 * @param id                 identificador de la decisión
 * @param incidentId         expediente afectado
 * @param fromDepartment     unidad anterior o null en la primera entrega
 * @param toDepartment       unidad receptora consultada en el catálogo actual
 * @param referredBy         responsable de la decisión
 * @param reason             justificación interna
 * @param referredAt         instante de la decisión
 * @param previousCategoryId categoría anterior, si existía
 * @param categoryId         categoría que se conservó o eligió
 */
public record DepartmentReferralDTO(UUID id, UUID incidentId, DepartmentSummaryDTO fromDepartment,
        DepartmentSummaryDTO toDepartment, UserSummaryDTO referredBy, String reason, Instant referredAt,
        UUID previousCategoryId, UUID categoryId) {
    /**
     * Proyecta la decisión persistida con los datos vigentes del catálogo.
     *
     * @param r decisión del expediente autorizado
     * @return detalle del historial interno
     */
    public static DepartmentReferralDTO from(DepartmentReferral r) {
        return new DepartmentReferralDTO(r.getId(), r.getIncident().getId(),
                DepartmentSummaryDTO.from(r.getFromDepartment()), DepartmentSummaryDTO.from(r.getToDepartment()),
                UserSummaryDTO.from(r.getReferredBy()), r.getReason(), r.getReferredAt(),
                r.getPreviousCategory() == null ? null : r.getPreviousCategory().getId(), r.getCategory().getId());
    }
}
