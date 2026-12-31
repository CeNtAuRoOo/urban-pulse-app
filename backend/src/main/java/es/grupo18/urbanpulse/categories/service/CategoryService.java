package es.grupo18.urbanpulse.categories.service;

import java.time.Clock;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import es.grupo18.urbanpulse.audit.outbox.AuditRecorder;
import es.grupo18.urbanpulse.audit.outbox.CatalogChanges;
import es.grupo18.urbanpulse.categories.dto.CategoryResponse;
import es.grupo18.urbanpulse.categories.dto.CreateCategoryRequest;
import es.grupo18.urbanpulse.categories.dto.PatchCategoryRequest;
import es.grupo18.urbanpulse.categories.model.Category;
import es.grupo18.urbanpulse.categories.repository.CategoryRepository;
import es.grupo18.urbanpulse.identity.repository.UserRepository;
import es.grupo18.urbanpulse.shared.error.ApiException;
import es.grupo18.urbanpulse.shared.error.UniqueViolation;
import es.grupo18.urbanpulse.shared.pagination.OffsetPage;
import es.grupo18.urbanpulse.shared.pagination.PageMetadata;
import es.grupo18.urbanpulse.shared.security.AccountAccess;
import es.grupo18.urbanpulse.shared.time.BusinessTime;
import es.grupo18.urbanpulse.shared.validation.BusinessText;

/**
 * Reglas y transacciones del catálogo; conserva nombres reservados y serializa PATCH por fila.
 */
@Service
public class CategoryService {

    private final CategoryRepository repository;

    private final UserRepository users;
    private final Clock clock;
    private final AuditRecorder recorder;

    /**
     * Configura el acceso transaccional al catálogo.
     *
     * @param users      bloqueo de la identidad administradora
     * @param clock      reloj de negocio de la escritura
     * @param recorder   registro transaccional de cambios
     * @param repository repositorio con unicidad y bloqueo de escritura
     */
    public CategoryService(CategoryRepository repository, UserRepository users, Clock clock, AuditRecorder recorder) {
        this.clock = clock;
        this.users = users;
        this.recorder = recorder;
        this.repository = repository;
    }

    /**
     * Lee las categorías y el total exacto sobre la misma instantánea del filtro.
     *
     * @param active   si se omite incluye activos e inactivos
     * @param page     número de página desde uno
     * @param pageSize tamaño de 1 a 100
     * @return resultados ordenados por nombre e identidad y total del mismo filtro
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OffsetPage<CategoryResponse> findAll(Boolean active, int page, int pageSize) {
        PageMetadata.validate(page, pageSize);
        return OffsetPage
                .from(repository.search(active, PageRequest.of(page - 1, pageSize)).map(CategoryResponse::from));
    }

    /**
     * Consulta una categoría sin filtrar su estado.
     *
     * @param id identidad persistida
     * @return los cuatro atributos públicos
     * @throws CategoryNotFoundException si la identidad no existe
     */
    @Transactional(readOnly = true)
    public CategoryResponse findById(UUID id) {
        return CategoryResponse.from(repository.findById(id).orElseThrow(CategoryNotFoundException::new));
    }

    /**
     * Normaliza y valida el alta antes de persistir; las categorías inactivas reservan su nombre.
     *
     * @param actor   administrador autenticado
     * @param version versión de credencial comprobada bajo bloqueo
     * @param request datos de alta; descripción y active pueden ser null
     * @return categoría creada con UUIDv7 y active true si se omitió o era null
     * @throws DuplicateCategoryException si otra fila reserva el nombre, incluida una carrera SQL
     * @throws ApiException               si los datos incumplen los límites del catálogo
     */
    @Transactional
    public CategoryResponse create(UUID actor, long version, CreateCategoryRequest request) {
        var admin = AccountAccess.administrator(users, actor, version, true);
        String name = normalizeName(request.name());
        validateDescription(request.description());
        assertUnique(name, null);
        var category = new Category(name, request.description(), request.active() == null || request.active());
        var result = persist(category);
        recorder.record("CATEGORY_CREATED", "CATEGORY", result.id(), admin.getId(), null, null,
                BusinessTime.after(clock.instant()), java.util.Map.of("active", String.valueOf(result.active())));
        return result;
    }

    /**
     * Bloquea la fila hasta finalizar la transacción y modifica solo los campos presentes. El índice único protege
     * también renombrados concurrentes; una infracción revierte todo el cambio.
     *
     * @param actor   administrador autenticado
     * @param version versión de credencial comprobada bajo bloqueo
     * @param id      identidad a conservar
     * @param request campos presentes; descripción vacía limpia el contenido
     * @return estado resultante, incluidos cambios concurrentes ya confirmados antes del bloqueo
     * @throws CategoryNotFoundException  si no existe la categoría
     * @throws DuplicateCategoryException si el nombre pertenece a otra categoría
     * @throws ApiException               si el parche está vacío o incumple las restricciones
     */
    @Transactional
    public CategoryResponse patch(UUID actor, long version, UUID id, PatchCategoryRequest request) {
        var admin = AccountAccess.administrator(users, actor, version, true);
        if (!request.isNotEmpty()) {
            throw invalid("Debe proporcionar al menos un campo para actualizar.");
        }
        validateDescription(request.description());
        String requestedName = request.name() == null ? null : normalizeName(request.name());
        Category category = repository.findForUpdate(id).orElseThrow(CategoryNotFoundException::new);
        var before = CategoryResponse.from(category);
        if (requestedName != null) {
            assertUnique(requestedName, id);
            category.setName(requestedName);
        }
        if (request.description() != null) {
            category.setDescription(request.description());
        }
        if (request.active() != null) {
            category.setActive(request.active());
        }
        var result = persist(category);
        if (!result.equals(before)) {
            recorder.record("CATEGORY_UPDATED", "CATEGORY", id, admin.getId(), null, null,
                    BusinessTime.after(clock.instant()),
                    CatalogChanges.details(before.active(), result.active(), !before.name().equals(result.name()),
                            false, !java.util.Objects.equals(before.description(), result.description())));
        }
        return result;
    }

    /**
     * Fuerza la escritura dentro de la transacción para detectar carreras. Solo SQLSTATE 23505 del índice de nombre se
     * traduce a duplicado; las demás causas se propagan.
     *
     * @param category entidad nueva o bloqueada
     * @return proyección de la entidad persistida
     * @throws DuplicateCategoryException si PostgreSQL rechaza un nombre ya reservado
     */
    private CategoryResponse persist(Category category) {
        try {
            return CategoryResponse.from(repository.saveAndFlush(category));
        } catch (DataIntegrityViolationException exception) {
            if (UniqueViolation.matches(exception, "uk_categories_name_normalized")) {
                throw new DuplicateCategoryException();
            }
            throw exception;
        }
    }

    /**
     * Comprueba el nombre con el mismo lower de PostgreSQL que usa el índice único. La comprobación preventiva no
     * sustituye la restricción SQL ante carreras.
     *
     * @param name nombre normalizado
     * @param id   identidad excluida al modificar; null para un alta
     * @throws DuplicateCategoryException si otra categoría, activa o inactiva, reserva el nombre
     */
    private void assertUnique(String name, UUID id) {
        boolean duplicate = id == null ? repository.existsByNormalizedName(name)
                : repository.existsByNormalizedNameAndIdNot(name, id);
        if (duplicate) {
            throw new DuplicateCategoryException();
        }
    }

    /**
     * Aplica String.trim, conserva espacios interiores y cuenta puntos de código Unicode.
     *
     * @param name nombre de entrada, posiblemente null
     * @return nombre no blanco de 2 a 100 puntos de código
     * @throws ApiException si falta el nombre o incumple los límites
     */
    private String normalizeName(String name) {
        String normalized = name == null ? "" : BusinessText.trim(name);
        int length = normalized.codePointCount(0, normalized.length());
        if (normalized.isBlank() || length < 2 || length > 100) {
            throw invalid("El nombre debe contener entre 2 y 100 caracteres.");
        }
        return normalized;
    }

    /**
     * Valida la descripción sin normalizarla ni recortarla.
     *
     * @param description texto opcional de hasta 500 puntos de código
     * @throws ApiException si supera el límite
     */
    private void validateDescription(String description) {
        if (!BusinessText.representable(description))
            throw invalid("La descripción contiene texto no válido.");
        if (description != null && description.codePointCount(0, description.length()) > 500) {
            throw invalid("La descripción no puede superar los 500 caracteres.");
        }
    }

    /**
     * Construye el error compartido de validación del catálogo.
     *
     * @param detail explicación pública sin datos de persistencia
     * @return error HTTP 422 VALIDATION_ERROR
     */
    private ApiException invalid(String detail) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR", detail);
    }
}
