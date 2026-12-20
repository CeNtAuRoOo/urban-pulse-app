package es.grupo18.urbanpulse.reports.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import es.grupo18.urbanpulse.audit.outbox.AuditRecorder;
import es.grupo18.urbanpulse.categories.repository.CategoryRepository;
import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.identity.repository.UserRepository;
import es.grupo18.urbanpulse.incidents.model.Coordinates;
import es.grupo18.urbanpulse.incidents.model.Incident;
import es.grupo18.urbanpulse.incidents.model.Location;
import es.grupo18.urbanpulse.incidents.repository.IncidentRepository;
import es.grupo18.urbanpulse.incidents.service.IncidentAccess;
import es.grupo18.urbanpulse.reports.api.ReportETags;
import es.grupo18.urbanpulse.reports.dto.UpdateReportRequest;
import es.grupo18.urbanpulse.reports.model.Report;
import es.grupo18.urbanpulse.reports.repository.ReportRepository;
import es.grupo18.urbanpulse.shared.error.ApiException;

import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReportServiceTest {
    private final IncidentRepository parents = mock(IncidentRepository.class);
    private final ReportRepository reports = mock(ReportRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final CategoryRepository categories = mock(CategoryRepository.class);
    private final AuditRecorder audit = mock(AuditRecorder.class);
    private final UUID actorId = UUID.randomUUID();
    private final UUID reportId = UUID.randomUUID();
    private final User actor = mock(User.class);
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final ReportService service = new ReportService(parents, reports, new ReportAccess(reports, parents),
            new IncidentAccess(users, parents), categories,
            Clock.fixed(Instant.parse("2026-11-05T10:00:00Z"), ZoneOffset.UTC), mapper,
            org.mockito.Mockito.mock(jakarta.persistence.EntityManager.class), audit,
            mock(es.grupo18.urbanpulse.shared.pagination.CursorCodec.class));

    @BeforeEach
    void activeCitizen() {
        when(actor.getId()).thenReturn(actorId);
        when(actor.isActive()).thenReturn(true);
        when(actor.isEmailVerified()).thenReturn(true);
        when(actor.globalRoles()).thenReturn(Set.of(RoleCode.CITIZEN));
        when(users.findUserWithRolesById(actorId)).thenReturn(Optional.of(actor));
        when(users.findForUpdate(actorId)).thenReturn(Optional.of(actor));
    }

    @Test
    void serviceItselfRejectsGlobalListingForCitizen() {
        assertStatus(() -> service.list(actorId, 0, 1, 20, null, null, null, null), 403);
        verifyNoInteractions(reports, audit);
    }

    @Test
    void ownershipIsCheckedBeforeMissingOrStalePrecondition() {
        var other = mock(User.class);
        when(other.getId()).thenReturn(UUID.randomUUID());
        var otherReport = report(other);
        when(reports.lockById(reportId)).thenReturn(Optional.of(otherReport));
        assertStatus(() -> service.patch(actorId, 0, reportId, null, patch()), 404);
        assertStatus(() -> service.patch(actorId, 0, reportId, "obsolete", patch()), 404);
        verifyNoInteractions(audit, categories);
    }

    @Test
    void currentSecurityStateIsRevalidatedInService() {
        assertStatus(() -> service.get(actorId, 1, reportId), 401);
        when(actor.isEmailVerified()).thenReturn(false);
        assertStatus(() -> service.get(actorId, 0, reportId), 403);
        when(actor.isActive()).thenReturn(false);
        assertStatus(() -> service.get(actorId, 0, reportId), 401);
        verifyNoInteractions(reports);
    }

    @Test
    void flushConflictBecomes412BeforeWritingAudit() {
        var mine = report(actor);
        when(reports.findById(reportId)).thenReturn(Optional.of(mine));
        when(reports.lockById(reportId)).thenReturn(Optional.of(mine));
        doThrow(new ObjectOptimisticLockingFailureException(Report.class, reportId)).when(reports).flush();
        assertStatus(() -> service.patch(actorId, 0, reportId,
                ReportETags.format(mapper, service.get(actorId, 0, reportId)), patch()), 412);
        verifyNoInteractions(audit);
    }

    private Report report(User reporter) {
        var result = new Report(reporter, "Bache grande", "Descripción suficiente",
                new Incident(null, new Location(new Coordinates(0.0, 0.0, null)),
                        Instant.parse("2026-11-05T09:00:00Z")),
                new Location(new Coordinates(0.0, 0.0, null)), Instant.parse("2026-11-05T09:00:00Z"));
        ReflectionTestUtils.setField(result, "id", reportId);
        ReflectionTestUtils.setField(result.getIncident(), "id", reportId);
        when(reports.parentId(reportId)).thenReturn(Optional.of(reportId));
        when(parents.lockParentKey(reportId)).thenReturn(Optional.of(reportId));
        return result;
    }

    private UpdateReportRequest patch() {
        var request = new UpdateReportRequest();
        request.setTitle("Título corregido");
        return request;
    }

    private void assertStatus(Runnable action, int expected) {
        assertThatThrownBy(action::run).isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).status().value()).isEqualTo(expected));
    }
}
