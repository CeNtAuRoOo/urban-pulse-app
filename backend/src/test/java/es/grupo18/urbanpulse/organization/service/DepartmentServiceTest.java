package es.grupo18.urbanpulse.organization.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.identity.repository.UserRepository;
import es.grupo18.urbanpulse.organization.dto.CreateDepartmentRequest;
import es.grupo18.urbanpulse.organization.dto.DepartmentResponse;
import es.grupo18.urbanpulse.organization.dto.PatchDepartmentRequest;
import es.grupo18.urbanpulse.organization.model.CatalogFields;
import es.grupo18.urbanpulse.organization.model.Department;
import es.grupo18.urbanpulse.organization.repository.DepartmentRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DepartmentServiceTest {

    @Test
    void listsAndReadsExistingDepartments() {
        var department = new Department(new CatalogFields("Unidad", "UNIT", null), true, Instant.EPOCH);
        when(departmentRepository.search(null, PageRequest.of(0, 20))).thenReturn(new PageImpl<>(List.of(department)));

        var departments = departmentService.findAll(null, 1, 20).data();
        assertThat(departments).hasSize(1);
        assertThat(departments.getFirst().name()).isEqualTo("Unidad");

        UUID id = UUID.randomUUID();
        when(departmentRepository.findById(id)).thenReturn(Optional.of(department));
        assertThat(departmentService.findById(id).code()).isEqualTo("UNIT");
    }

    @Test
    void rejectsDuplicateNameAndMissingPatch() {
        authorize();
        when(departmentRepository.existsByNameIgnoreCase("Unidad")).thenReturn(true);
        assertThatThrownBy(
                () -> departmentService.create(actor, 0, new CreateDepartmentRequest("Unidad", "UNIT", null, true)))
                        .isInstanceOf(DuplicateDepartmentException.class);
        UUID id = UUID.randomUUID();
        assertThatThrownBy(
                () -> departmentService.patch(actor, 0, id, new PatchDepartmentRequest(null, null, null, false)))
                        .isInstanceOf(DepartmentNotFoundException.class);
        verify(departmentRepository, never()).saveAndFlush(any());
    }

    @Test
    void onlyKnownUniqueConstraintViolationsBecomeConflicts() {
        authorize();
        var request = new CreateDepartmentRequest("Unidad", "UNIT", null, true);
        var unique = new org.hibernate.exception.ConstraintViolationException("private SQL",
                new java.sql.SQLException("private SQL", "23505"), "uk_departments_code_normalized");
        when(departmentRepository.saveAndFlush(any()))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("private", unique));
        assertThatThrownBy(() -> departmentService.create(actor, 0, request))
                .isInstanceOf(DuplicateDepartmentException.class);
        var other = new org.springframework.dao.DataIntegrityViolationException("other");
        org.mockito.Mockito.doThrow(other).when(departmentRepository).saveAndFlush(any());
        assertThatThrownBy(() -> departmentService.create(actor, 0, request)).isSameAs(other);
    }

    @Test
    void serviceAndEntityCountUnicodeCodePoints() {
        authorize();
        String symbol = "\uD83D\uDE00";
        for (String name : java.util.List.of(symbol, symbol.repeat(121))) {
            assertThatThrownBy(
                    () -> departmentService.create(actor, 0, new CreateDepartmentRequest(name, "OK", null, true)))
                            .isInstanceOf(InvalidDepartmentException.class);
            assertThatThrownBy(() -> new CatalogFields(name, "OK", null)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new CatalogFields("Unicode", "OK", symbol.repeat(501)))
                .isInstanceOf(IllegalArgumentException.class);
        when(departmentRepository.saveAndFlush(any(Department.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        var created = departmentService.create(actor, 0,
                new CreateDepartmentRequest(symbol.repeat(120), "OK", symbol.repeat(500), true));
        assertThat(created.name()).isEqualTo(symbol.repeat(120));
        assertThat(created.description()).isEqualTo(symbol.repeat(500));
    }

    @Test
    void validatesNormalizedBounds() {
        try (var factory = jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            for (String value : java.util.List.of("", " ", "a", "a".repeat(121))) {
                assertThat(validator.validate(new CreateDepartmentRequest(value, "OK", null, null))).isNotEmpty();
            }
            for (String value : java.util.List.of("", " ", "a", "a".repeat(21), "áá", "A B")) {
                assertThat(validator.validate(new CreateDepartmentRequest("Valid", value, null, null))).isNotEmpty();
            }
            assertThat(validator.validate(new CreateDepartmentRequest(" aA ", " ab ", "x".repeat(500), null)))
                    .isEmpty();
            assertThat(validator.validate(new CreateDepartmentRequest("a".repeat(120), "A".repeat(20), null, false)))
                    .isEmpty();
            assertThat(validator.validate(new PatchDepartmentRequest(null, null, null, null))).isNotEmpty();
        }
    }

    @Mock
    private DepartmentRepository departmentRepository;

    @Mock
    UserRepository users;

    @Mock
    private es.grupo18.urbanpulse.audit.outbox.AuditRecorder recorder;

    private DepartmentService departmentService;

    @Test
    void createNormalizesNameAndCodeAndDefaultsToActive() {
        authorize();
        when(departmentRepository.saveAndFlush(any(Department.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        DepartmentResponse result = departmentService.create(actor, 0,
                new CreateDepartmentRequest("  Mantenimiento Urbano  ", " mant ", "Descripción", null));

        assertThat(result.name()).isEqualTo("Mantenimiento Urbano");
        assertThat(result.code()).isEqualTo("MANT");
        assertThat(result.active()).isTrue();
        verify(departmentRepository).saveAndFlush(any(Department.class));
    }

    @Test
    void createRejectsDuplicateCode() {
        authorize();
        when(departmentRepository.existsByNameIgnoreCase("Limpieza")).thenReturn(false);
        when(departmentRepository.existsByCodeIgnoreCase("LIMP")).thenReturn(true);

        assertThatThrownBy(
                () -> departmentService.create(actor, 0, new CreateDepartmentRequest("Limpieza", "limp", null, true)))
                        .isInstanceOf(DuplicateDepartmentException.class).hasMessageContaining("código");

        verify(departmentRepository, never()).saveAndFlush(any(Department.class));
    }

    @Test
    void patchOnlyChangesProvidedFields() {
        authorize();
        UUID id = UUID.randomUUID();
        Department existing = new Department(new CatalogFields("Limpieza", "LIMP", "Original"), true, Instant.EPOCH);
        when(departmentRepository.findForUpdate(id)).thenReturn(Optional.of(existing));
        when(departmentRepository.existsByNameIgnoreCaseAndIdNot("Limpieza", id)).thenReturn(false);
        when(departmentRepository.existsByCodeIgnoreCaseAndIdNot("LIMP", id)).thenReturn(false);
        when(departmentRepository.saveAndFlush(any(Department.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        DepartmentResponse result = departmentService.patch(actor, 0, id,
                new PatchDepartmentRequest(null, null, "Actualizada", false));

        assertThat(result.name()).isEqualTo("Limpieza");
        assertThat(result.code()).isEqualTo("LIMP");
        assertThat(result.description()).isEqualTo("Actualizada");
        assertThat(result.active()).isFalse();
    }

    @Test
    void findByIdThrowsNotFoundForUnknownDepartment() {
        UUID id = UUID.randomUUID();
        when(departmentRepository.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> departmentService.findById(id)).isInstanceOf(DepartmentNotFoundException.class);
    }

    private final UUID actor = UUID.randomUUID();

    @BeforeEach
    void configureService() {
        departmentService = new DepartmentService(departmentRepository, users, Clock.systemUTC(), recorder);
    }

    private void authorize() {
        var admin = org.mockito.Mockito.mock(User.class);
        when(admin.isActive()).thenReturn(true);
        when(admin.isEmailVerified()).thenReturn(true);
        when(admin.globalRoles()).thenReturn(Set.of(RoleCode.CITIZEN, RoleCode.ADMIN));
        when(users.findForUpdate(actor)).thenReturn(Optional.of(admin));
    }
}
