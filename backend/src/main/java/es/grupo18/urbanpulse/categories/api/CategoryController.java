package es.grupo18.urbanpulse.categories.api;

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

import es.grupo18.urbanpulse.categories.dto.CategoryResponse;
import es.grupo18.urbanpulse.categories.dto.CreateCategoryRequest;
import es.grupo18.urbanpulse.categories.dto.PatchCategoryRequest;
import es.grupo18.urbanpulse.categories.service.CategoryNotFoundException;
import es.grupo18.urbanpulse.categories.service.CategoryService;
import es.grupo18.urbanpulse.shared.pagination.OffsetPage;
import es.grupo18.urbanpulse.shared.security.DatabaseJwtAuthenticationConverter;

/**
 * Operaciones HTTP del catálogo, con autorización central y DTO independientes de JPA.
 */
@RestController
@RequestMapping("/api/v1/categories")
public class CategoryController {

    private final CategoryService categoryService;

    /**
     * Configura el adaptador REST del catálogo.
     *
     * @param categoryService servicio transaccional
     */
    public CategoryController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    /**
     * Consulta el catálogo completo o su subconjunto según actividad.
     *
     * @param active   si se omite incluye activos e inactivos
     * @param page     número de página desde uno
     * @param pageSize tamaño de 1 a 100
     * @return resultados ordenados por nombre e identidad y total del mismo filtro
     */
    @GetMapping(produces = "application/json;charset=UTF-8")
    public OffsetPage<CategoryResponse> findAll(@RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize) {
        return categoryService.findAll(active, page, pageSize);
    }

    /**
     * Consulta una categoría con correo verificado, aunque esté inactiva.
     *
     * @param categoryId UUID de ruta
     * @return proyección pública
     * @throws CategoryNotFoundException si no existe la categoría
     */
    @GetMapping(value = "/{categoryId}", produces = "application/json;charset=UTF-8")
    public CategoryResponse findById(@PathVariable UUID categoryId) {
        return categoryService.findById(categoryId);
    }

    /**
     * Da de alta una categoría; la seguridad compartida exige ADMIN global verificado.
     *
     * @param jwt     identidad y versión de credencial del administrador
     * @param request datos normalizados y validados
     * @return HTTP 201 con proyección y URI absoluta en Location
     */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = "application/json;charset=UTF-8")
    public ResponseEntity<CategoryResponse> create(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateCategoryRequest request) {
        CategoryResponse response = categoryService.create(DatabaseJwtAuthenticationConverter.subject(jwt),
                DatabaseJwtAuthenticationConverter.version(jwt), request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest().path("/{categoryId}")
                .buildAndExpand(response.id()).toUri();
        return ResponseEntity.status(HttpStatus.CREATED).location(location).body(response);
    }

    /**
     * Modifica los campos presentes; exige ADMIN global verificado y conserva el UUID.
     *
     * @param jwt        identidad y versión de credencial del administrador
     * @param categoryId identidad del recurso
     * @param request    campos validados; omisión conserva y null JSON se rechaza
     * @return proyección pública actualizada
     */
    @PatchMapping(value = "/{categoryId}", consumes = MediaType.APPLICATION_JSON_VALUE, produces = "application/json;charset=UTF-8")
    public CategoryResponse patch(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID categoryId,
            @Valid @RequestBody PatchCategoryRequest request) {
        return categoryService.patch(DatabaseJwtAuthenticationConverter.subject(jwt),
                DatabaseJwtAuthenticationConverter.version(jwt), categoryId, request);
    }
}
