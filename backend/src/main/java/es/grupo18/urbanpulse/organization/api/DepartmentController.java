package es.grupo18.urbanpulse.organization.api;

import java.net.URI;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import es.grupo18.urbanpulse.organization.dto.CreateDepartmentRequest;
import es.grupo18.urbanpulse.organization.dto.DepartmentResponse;
import es.grupo18.urbanpulse.organization.dto.PatchDepartmentRequest;
import es.grupo18.urbanpulse.organization.service.DepartmentNotFoundException;
import es.grupo18.urbanpulse.organization.service.DepartmentService;
import es.grupo18.urbanpulse.shared.pagination.OffsetPage;
import es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter;

/** Operaciones REST del catálogo municipal, con DTO independientes de JPA. */
@RestController
@RequestMapping("/api/v1/departments")
public class DepartmentController {

    private final DepartmentService departmentService;

    /**
     * Configura el adaptador HTTP del catálogo.
     *
     * @param departmentService servicio transaccional compartido
     */
    public DepartmentController(DepartmentService departmentService) {
        this.departmentService = departmentService;
    }

    /**
     * Consulta las unidades municipales en orden de nombre e identificador.
     *
     * @param active si se omite incluye activos e inactivos
     * @param page número de página desde uno
     * @param pageSize tamaño de 1 a 100
     * @return resultados ordenados por nombre e identidad y total del mismo filtro
     */
    @GetMapping(produces = "application/json;charset=UTF-8")
    public OffsetPage<DepartmentResponse> findAll(@RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize) {
        return departmentService.findAll(active, page, pageSize);
    }

    /**
     * Consulta una unidad conservando la visibilidad de departamentos inactivos.
     *
     * @param departmentId UUID de la unidad
     * @return proyección pública del departamento
     * @throws DepartmentNotFoundException si no existe la unidad
     */
    @GetMapping(value = "/{departmentId}", produces = "application/json;charset=UTF-8")
    public DepartmentResponse findById(@PathVariable UUID departmentId) {
        return departmentService.findById(departmentId);
    }

    /**
     * Da de alta una unidad; la cadena de seguridad exige correo verificado y ADMIN.
     *
     * @param jwt identidad y versión de credencial del administrador
     * @param request datos validados de alta
     * @return HTTP 201 con la proyección creada y cabecera Location
     */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = "application/json;charset=UTF-8")
    public ResponseEntity<DepartmentResponse> create(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateDepartmentRequest request) {
        DepartmentResponse response = departmentService.create(DatabaseJwtAuthenticationConverter.subject(jwt),
                DatabaseJwtAuthenticationConverter.version(jwt), request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest().path("/{departmentId}")
                .buildAndExpand(response.id()).toUri();
        return ResponseEntity.status(HttpStatus.CREATED).location(location).body(response);
    }

    /**
     * Modifica los campos presentes sin eliminar la unidad; exige ADMIN verificado.
     *
     * @param jwt identidad y versión de credencial del administrador
     * @param departmentId UUID de la unidad
     * @param request      campos validados; omitir conserva, null explícito no se admite
     * @return proyección resultante de la actualización
     */
    @PatchMapping(value = "/{departmentId}", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = "application/json;charset=UTF-8")
    public DepartmentResponse patch(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID departmentId,
            @Valid @RequestBody PatchDepartmentRequest request) {
        return departmentService.patch(DatabaseJwtAuthenticationConverter.subject(jwt),
                DatabaseJwtAuthenticationConverter.version(jwt), departmentId, request);
    }
}
