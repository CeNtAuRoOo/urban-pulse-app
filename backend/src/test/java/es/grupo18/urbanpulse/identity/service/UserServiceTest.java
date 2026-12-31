
package es.grupo18.urbanpulse.identity.service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.EntityNotFoundException;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import es.grupo18.urbanpulse.identity.dto.AdminUpdateUserRequest;
import es.grupo18.urbanpulse.identity.dto.DepartmentMembershipDTO;
import es.grupo18.urbanpulse.identity.dto.UpdateMyProfileRequest;
import es.grupo18.urbanpulse.identity.dto.UserDTO;
import es.grupo18.urbanpulse.identity.model.Role;
import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.identity.repository.UserRepository;
import es.grupo18.urbanpulse.organization.model.Department;
import es.grupo18.urbanpulse.organization.model.DepartmentMembership;
import es.grupo18.urbanpulse.organization.repository.DepartmentMembershipRepository;
import es.grupo18.urbanpulse.shared.error.ApiException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository users;

    @Mock
    private DepartmentMembershipRepository memberships;

    @Mock
    private AccountWork work;

    /** Cuenta administrativa vigente, independiente del usuario editado. */
    private UUID administrator() {
        UUID actor = UUID.randomUUID();
        User admin = mock(User.class);
        when(users.findUserWithRolesById(actor)).thenReturn(Optional.of(admin));
        when(admin.isActive()).thenReturn(true);
        when(admin.isEmailVerified()).thenReturn(true);
        when(admin.globalRoles()).thenReturn(Set.of(RoleCode.CITIZEN, RoleCode.ADMIN));
        return actor;
    }

    @Mock
    private es.grupo18.urbanpulse.audit.outbox.AuditRecorder recorder;

    @InjectMocks
    private UserService userService;

    private UUID userId;
    private User user;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        user = mock(User.class);
    }

    private void configureUser() {
        configureSummary();
        when(user.getEmail()).thenReturn("prueba@urbanpulse.com");
        when(user.getCreatedAt()).thenReturn(Instant.now());
    }

    private void configureSummary() {
        when(user.getId()).thenReturn(userId);
        when(user.getDisplayName()).thenReturn("Usuario Prueba");
        when(user.isEmailVerified()).thenReturn(true);
        when(user.isActive()).thenReturn(true);
        when(user.globalRoles()).thenReturn(Set.of(RoleCode.CITIZEN));
    }

    @Test
    void getMeReturnsUserProfile() {
        configureUser();

        when(users.findById(userId)).thenReturn(Optional.of(user));

        UserDTO result = userService.getMe(userId);

        assertNotNull(result);
        assertEquals(userId, result.id());
        assertEquals("Usuario Prueba", result.displayName());
        assertEquals("prueba@urbanpulse.com", result.email());
        assertTrue(result.emailVerified());
        assertTrue(result.active());
        assertEquals(Set.of(RoleCode.CITIZEN), result.roles());

        verify(users).findById(userId);
        verifyNoInteractions(memberships);
    }

    @Test
    void getMeThrowsWhenUserDoesNotExist() {
        when(users.findById(userId)).thenReturn(Optional.empty());

        assertThrows(EntityNotFoundException.class, () -> userService.getMe(userId));

        verify(users).findById(userId);
    }

    @Test
    void updateMeChangesDisplayName() {
        realAccount();

        when(users.findForUpdate(userId)).thenReturn(Optional.of(user));

        UpdateMyProfileRequest request = new UpdateMyProfileRequest("Nuevo Nombre");

        UserDTO result = userService.updateMe(userId, 0, request);

        assertEquals("Nuevo Nombre", user.getDisplayName());
        assertEquals("Nuevo Nombre", result.displayName());
    }

    @Test
    void updateMeThrowsWhenUserDoesNotExist() {
        when(users.findForUpdate(userId)).thenReturn(Optional.empty());

        UpdateMyProfileRequest request = new UpdateMyProfileRequest("Nuevo Nombre");

        assertEquals(401,
                assertThrows(ApiException.class, () -> userService.updateMe(userId, 0, request)).status().value());

        verify(user, never()).updateDisplayName(anyString());
    }

    @Test
    void getUserByIdReturnsUser() {
        configureUser();

        when(users.findUserWithRolesById(userId)).thenReturn(Optional.of(user));

        UserDTO result = userService.getUserById(userId);

        assertNotNull(result);
        assertEquals(userId, result.id());
        assertEquals("Usuario Prueba", result.displayName());

        verify(users).findUserWithRolesById(userId);
    }

    @Test
    void getUserByIdThrowsWhenUserDoesNotExist() {
        when(users.findUserWithRolesById(userId)).thenReturn(Optional.empty());

        assertThrows(EntityNotFoundException.class, () -> userService.getUserById(userId));
    }

    private void realAccount() {
        user = org.mockito.Mockito.spy(new User("Usuario Prueba", "prueba@example.org", "x".repeat(60),
                Instant.parse("2025-01-01T00:00:00Z")));
        user.verifyEmail();
        when(user.getId()).thenReturn(userId);
        when(user.globalRoles()).thenReturn(Set.of(RoleCode.CITIZEN));
    }

    @Test
    void updateUserChangesActiveStatusOnceAndNeverRestoresOldTokens() {
        realAccount();
        when(users.findForUpdate(userId)).thenReturn(Optional.of(user));
        UUID actor = administrator();
        var request = new AdminUpdateUserRequest(false);
        var at = Instant.parse("2026-01-01T00:00:00Z");
        when(work.withdraw(actor, userId, user.getUpdatedAt())).thenReturn(at);
        org.mockito.Mockito.doAnswer(call -> {
            org.springframework.test.util.ReflectionTestUtils.invokeMethod(user, "updated");
            org.springframework.test.util.ReflectionTestUtils.invokeMethod(user, "clearStatusTime");
            return null;
        }).when(users).flush();

        UserDTO result = userService.updateUser(actor, 0, userId, request);
        org.junit.jupiter.api.Assertions.assertFalse(result.active());
        org.junit.jupiter.api.Assertions.assertFalse(user.isActive());
        assertEquals(at, user.getUpdatedAt());
        assertEquals(1L, user.getTokenVersion());
        org.junit.jupiter.api.Assertions.assertFalse(userService.updateUser(actor, 0, userId, request).active());
        verify(recorder).record("USER_DEACTIVATED", "USER", userId, actor, null, null, at, java.util.Map.of());

        var activate = new AdminUpdateUserRequest(true);
        assertTrue(userService.updateUser(actor, 0, userId, activate).active());
        assertTrue(userService.updateUser(actor, 0, userId, activate).active());
        assertEquals(1L, user.getTokenVersion());
        verify(recorder).record("USER_ACTIVATED", "USER", userId, actor, null, null, user.getUpdatedAt(),
                java.util.Map.of());
        org.mockito.Mockito.verifyNoMoreInteractions(recorder);
    }

    @Test
    void updateUserThrowsWhenUserDoesNotExist() {
        when(users.findForUpdate(userId)).thenReturn(Optional.empty());

        UUID actor = administrator();
        AdminUpdateUserRequest request = new AdminUpdateUserRequest(false);

        assertThrows(EntityNotFoundException.class, () -> userService.updateUser(actor, 0, userId, request));

        verify(user, never()).deactivate(any());
        verify(user, never()).reactivate();
    }

    @Test
    void getUsersReturnsPaginatedResults() {
        configureSummary();

        Page<User> page = new PageImpl<>(List.of(user), PageRequest.of(0, 20), 1);

        when(users.searchUsers(isNull(), isNull(), any(Pageable.class))).thenReturn(page);

        var result = userService.getUsers(1, 20, null, null);

        assertNotNull(result);
        assertEquals(1, result.data().size());
        assertEquals(userId, result.data().get(0).id());

        assertEquals(1, result.pagination().page());
        assertEquals(20, result.pagination().pageSize());
        assertEquals(1, result.pagination().totalItems());
        assertEquals(1, result.pagination().totalPages());

        verify(users).searchUsers(isNull(), isNull(), any(Pageable.class));
    }

    @Test
    void getUsersPassesFiltersAndPagination() {
        configureSummary();

        Page<User> page = new PageImpl<>(List.of(user), PageRequest.of(1, 10), 11);

        when(users.searchUsers(eq(RoleCode.CITIZEN), eq(true), any(Pageable.class))).thenReturn(page);

        var result = userService.getUsers(2, 10, RoleCode.CITIZEN, true);

        assertEquals(2, result.pagination().page());
        assertEquals(10, result.pagination().pageSize());
        assertEquals(11, result.pagination().totalItems());
        assertEquals(2, result.pagination().totalPages());

        verify(users).searchUsers(eq(RoleCode.CITIZEN), eq(true),
                argThat(pageable -> pageable.getPageNumber() == 1 && pageable.getPageSize() == 10
                        && pageable.getSort().getOrderFor("createdAt").getDirection() == Sort.Direction.DESC
                        && pageable.getSort().getOrderFor("id").getDirection() == Sort.Direction.ASC));
    }

    @Test
    void membershipProjectionIncludesEpisodeIdAndNoProfileExpansion() {
        UUID episode = UUID.randomUUID();
        UUID departmentId = UUID.randomUUID();
        Instant joinedAt = Instant.parse("2026-01-10T09:00:00Z");
        Department department = mock(Department.class);
        Role role = mock(Role.class);
        DepartmentMembership membership = mock(DepartmentMembership.class);

        when(department.getId()).thenReturn(departmentId);
        when(department.getName()).thenReturn("Mantenimiento Urbano");
        when(department.getCode()).thenReturn("MANT");
        when(department.getDescription()).thenReturn("Conservación urbana.");
        when(department.isActive()).thenReturn(true);
        when(role.getCode()).thenReturn(RoleCode.TECHNICIAN);
        when(membership.getId()).thenReturn(episode);
        when(membership.getDepartment()).thenReturn(department);
        when(membership.getRole()).thenReturn(role);
        when(membership.getJoinedAt()).thenReturn(joinedAt);
        when(membership.getLeftAt()).thenReturn(null);

        var result = DepartmentMembershipDTO.from(membership);
        assertEquals(episode, result.id());
        assertEquals(RoleCode.TECHNICIAN, result.role());
        assertEquals("MANT", result.department().code());
        assertEquals(joinedAt, result.joinedAt());
        assertEquals(null, result.leftAt());
        verifyNoInteractions(memberships);
    }
}
