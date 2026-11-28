package es.grupo18.urbanpulse.organization.dto;

import java.util.UUID;

import es.grupo18.urbanpulse.organization.model.Department;

/**
 * Identificación del departamento responsable para el seguimiento operativo.
 *
 * @param id   identificador público del departamento
 * @param code código vigente del catálogo
 * @param name nombre actual de la unidad
 */
public record DepartmentSummaryDTO(UUID id, String name, String code) {

    /**
     * Proyecta la unidad responsable del expediente.
     *
     * @param department unidad responsable, ausente durante la gestión central
     * @return identificación pública o null si aún no hay departamento
     */
    public static DepartmentSummaryDTO from(Department department) {
        return department == null ? null
                : new DepartmentSummaryDTO(department.getId(), department.getName(), department.getCode());
    }
}
