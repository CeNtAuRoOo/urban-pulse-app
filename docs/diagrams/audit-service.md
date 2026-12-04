# Auditoría: contenedores y autorización delegada

Revisión 2026-12-02, DD-009 en borrador. El contrato REST interno está implementado en el backend; el Compose independiente lo sustituye por un doble HTTP. Publicación de negocio y frontend siguen pendientes.

```mermaid
flowchart LR
    F[Frontend] -->|REST + JWT existente| B[Backend principal]
    F -.->|Cliente de auditoría pendiente| A[Audit Service]
    A -->|REST restringido + Bearer + clave técnica| B
    B --> P[(PostgreSQL principal)]
    B -.->|Outbox y publicación futuras| Q[RabbitMQ]
    S[Publicador sintético] --> Q
    Q -->|Eventos JSON v1| A
    A --> D[(PostgreSQL auditoría)]
    A -->|Alternativa local de desarrollo| T[Doble HTTP backend-fixture]
```

Auditoría no tiene conexión a PostgreSQL principal ni clave JWT. La ingesta solo depende de RabbitMQ y la base propia. Las consultas protegidas requieren backend disponible.

```mermaid
sequenceDiagram
    participant F as Cliente
    participant A as Filtro de auditoría
    participant B as Backend: seguridad y ReportAccess
    participant D as Base de auditoría
    F->>A: GET historial + Bearer original
    A->>B: GET history-context + Bearer + clave técnica
    B-->>A: Contexto autorizado y capacidades
    A->>D: Consulta/proyección del ámbito confirmado
    D-->>A: Página y total
    A->>B: Revalidar mismo contexto
    alt Contexto estable
        B-->>A: Contexto equivalente
        A-->>F: 200 + no-store
    else Denegación o fallo
        B-->>A: 401 / 403 / 404 / fallo
        A-->>F: Error seguro; descartar datos
    else Cambio todavía autorizado
        B-->>A: Nuevo contexto
        A->>D: Repetir una vez con nuevo ámbito
        A->>B: Última revalidación
        A-->>F: Datos si estable; si no 503
    end
```

El contexto de lectura de un técnico depende de su asignación individual o de su pertenencia vigente al equipo que ejecuta el trabajo. La última revalidación es el punto de decisión; no hay instantánea distribuida. Los detalles de contrato, seguridad y limitaciones están en [decisiones](../../audit-service/docs/decisions.md), [OpenAPI interno](../api/audit-internal/openapi.yaml) y [DD-009](../design-docs/DD-009-auditoría.md).
