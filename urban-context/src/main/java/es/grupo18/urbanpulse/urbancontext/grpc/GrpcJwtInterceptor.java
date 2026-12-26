package es.grupo18.urbanpulse.urbancontext.grpc;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;

@Component
public class GrpcJwtInterceptor implements ServerInterceptor {

    private static final Metadata.Key<String> AUTH_KEY =
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final JwtDecoder jwtDecoder;

    public GrpcJwtInterceptor(JwtDecoder jwtDecoder) {
        this.jwtDecoder = jwtDecoder;
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            ServerCall<ReqT, RespT> call,
            Metadata headers,
            ServerCallHandler<ReqT, RespT> next) {

        String method = call.getMethodDescriptor().getFullMethodName();

        // Health checks are public (for k8s/docker probes)
        if (method.equals("grpc.health.v1.Health/Check")) {
            return next.startCall(call, headers);
        }

        String authHeader = headers.get(AUTH_KEY);
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            call.close(Status.UNAUTHENTICATED
                    .withDescription("Missing or invalid authorization metadata"), new Metadata());
            return new ServerCall.Listener<>() {};
        }

        try {
            Jwt jwt = jwtDecoder.decode(authHeader.substring(7));
            var auth = new JwtAuthenticationToken(jwt);
            SecurityContextHolder.getContext().setAuthentication(auth);
            Context ctx = Context.current().withValue(SECURITY_CONTEXT_KEY, auth);
            return Contexts.interceptCall(ctx, call, headers, next);
        } catch (Exception e) {
            call.close(Status.UNAUTHENTICATED
                    .withDescription("Invalid or expired token"), new Metadata());
            return new ServerCall.Listener<>() {};
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    public static final Context.Key<JwtAuthenticationToken> SECURITY_CONTEXT_KEY =
            Context.key("securityContext");
}