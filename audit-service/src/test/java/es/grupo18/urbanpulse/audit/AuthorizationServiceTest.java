package es.grupo18.urbanpulse.audit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.UUID;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import es.grupo18.urbanpulse.audit.exception.ApiException;
import es.grupo18.urbanpulse.audit.security.*;
import es.grupo18.urbanpulse.shared.observability.OperationMetrics;

class AuthorizationServiceTest {
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final OperationMetrics metrics = new OperationMetrics(registry);
    final BackendIdentityClient backend = mock(BackendIdentityClient.class);
    final AuthorizationService service = new AuthorizationService(backend, metrics);
    final AuthorizedContext context = new AuthorizedContext(1, UUID.randomUUID(), true, "v1", null);
    final DelegatedAuthentication auth = new DelegatedAuthentication("opaque-original", context);
    @Test void cannotReturnReadDataWhenBackendFailsAtFinalCheck() {
        when(backend.authorize("opaque-original", null)).thenThrow(new BackendUnavailableException());
        assertThatThrownBy(() -> service.query(auth, null, c -> "protected")).isInstanceOf(BackendUnavailableException.class);
    }
    @Test void tokenRevocationAtFinalCheckRejectsResponse() {
        when(backend.authorize("opaque-original", null)).thenThrow(new ApiException(401, "UNAUTHORIZED", "revoked"));
        assertThatThrownBy(() -> service.query(auth, null, c -> "protected")).isInstanceOf(ApiException.class);
        verify(backend).authorize("opaque-original", null);
    }
    @Test void permissionRevocationAtFinalCheckRejectsResponse() {
        when(backend.authorize("opaque-original", null)).thenReturn(new AuthorizedContext(1, context.userId(), false, "v2", null));
        assertThatThrownBy(() -> service.query(auth, null, c -> "protected")).isInstanceOf(ApiException.class);
        assertThat(registry.find("urbanpulse.audit.context.changes").counters()).isEmpty();
    }

    @Test void repeatedContextChangesCountOneRetryAndOneRejectionDespiteTwoSuccessfulQueries() {
        var changed = new AuthorizedContext(1, context.userId(), true, "v2", null);
        when(backend.authorize("opaque-original", null)).thenReturn(changed, context);

        assertThatThrownBy(() -> service.query(auth, null, c -> "protected"))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.status()).isEqualTo(503);
                    assertThat(error.code()).isEqualTo("AUTHORIZATION_CHANGED");
                });
        assertThat(registry.get("urbanpulse.operation").tag("operation", "audit_query")
                .tag("outcome", "success").timer().count()).isEqualTo(2);
        for (String outcome : new String[] { "retry", "rejected" }) {
            assertThat(registry.get("urbanpulse.audit.context.changes").tag("outcome", outcome)
                    .counter().count()).isOne();
        }
    }
}
