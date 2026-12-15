# Verificación del microservicio de auditoría

- **Proyecto:** UrbanPulse — Grupo 18
- **Documento de referencia:** [DD-009 — Microservicio de auditoría](../../docs/design-docs/DD-009-auditoría.md)
- **Fecha de verificación:** 2026-12-03
- **Rama:** `feature/audit-service`
- **Alcance:** Primera entrega del microservicio.

## 1. Objetivo

Verificar el funcionamiento independiente del microservicio de auditoría, la recepción fiable de acontecimientos mediante RabbitMQ, la persistencia idempotente, las consultas REST y la autenticación y autorización delegadas en el backend principal.

Esta verificación no acredita todavía la publicación automática de acontecimientos de negocio mediante Transactional Outbox ni la integración con el frontend.

## 2. Entorno de pruebas

- Java 25 y Spring Boot 4.1.3.
- Maven, JUnit y Testcontainers.
- PostgreSQL 18.
- RabbitMQ 4.2.
- Docker Compose.
- Windows y PowerShell 7.7.0 para el script de verificación.
- Datos sintéticos y cuentas del seed de desarrollo.
- Doble HTTP para las pruebas independientes de auditoría y backend real para las comprobaciones conjuntas de autorización.

## 3. Pruebas automatizadas

### 3.1. Microservicio de auditoría

Comando ejecutado desde la raíz del repositorio:

```bash
mvn -B -ntp -f audit-service/pom.xml clean verify -Pintegration
```

| Tipo de prueba | Ejecutadas | Fallos | Errores | Omitidas |
| -------------- | ---------: | -----: | ------: | -------: |
| Unitarias      |         24 |      0 |       0 |        0 |
| Integración    |         25 |      0 |       0 |        0 |
| Total          |         49 |      0 |       0 |        0 |

Resultado final: `BUILD SUCCESS`.

Duración: 1 minuto y 4 segundos.

Las pruebas utilizan PostgreSQL y RabbitMQ reales mediante Testcontainers. Se comprueba el contrato de acontecimientos, la persistencia, la idempotencia, el tratamiento de mensajes inválidos, los conflictos de integridad, la confirmación posterior al commit, la autorización delegada, la proyección del historial, los filtros y las estadísticas.

### 3.2. Backend principal

Se ejecutó inicialmente una selección de pruebas de integración centrada en los cambios de seguridad y sus posibles regresiones:

```powershell
mvn -B -ntp -f backend/pom.xml verify -Ppostgres-it '-Dit.test=AuditAccessPostgresIT,AuthenticationPostgresIT,ReportPostgresIT'
```

Resultado: 226 pruebas unitarias y 33 pruebas de integración superadas.

Posteriormente se ejecutó la suite completa:

```bash
mvn -B -ntp -f backend/pom.xml clean verify -Ppostgres-it
```

Resultado final: `BUILD SUCCESS`, con 234 pruebas de integración superadas, sin fallos, errores ni omisiones.

Duración de la ejecución completa: 8 minutos y 19 segundos.

### 3.3. Resumen de resultados

| Componente                 | Unitarias | Integración | Total |
| -------------------------- | --------: | ----------: | ----: |
| Microservicio de auditoría |        24 |          25 |    49 |
| Backend principal          |       226 |         234 |   460 |
| Total                      |       250 |         259 |   509 |

Las 33 pruebas de integración de la ejecución inicial del backend están incluidas en la suite completa y no se contabilizan nuevamente.

No se han detectado regresiones en las suites ejecutadas.

## 4. Verificación mediante Docker Compose

Se construyó y arrancó el entorno independiente:

```bash
docker compose --env-file audit-service/.env.example -f compose.audit.yaml up --build -d --remove-orphans
```

Se verificó el arranque de PostgreSQL, RabbitMQ, el servicio de auditoría y el doble HTTP del backend.

| Endpoint                     | Resultado con dependencias disponibles |
| ---------------------------- | -------------------------------------- |
| `/actuator/health/liveness`  | 200 — UP                               |
| `/actuator/health/queries`   | 200 — UP                               |
| `/actuator/health/ingestion` | 200 — UP                               |

Los acontecimientos almacenados permanecieron disponibles tras recrear el contenedor de auditoría.

## 5. Persistencia e idempotencia

Se publicó un acontecimiento sintético mediante `scripts/publish-fixture.py`, con mensaje persistente y confirmación de publicación por RabbitMQ.

Identificador del acontecimiento:

`019b0000-0000-7000-8000-31a829c46346`

Se verificó su disponibilidad mediante la API de auditoría y posteriormente se volvió a publicar el mismo mensaje.

El número total de acontecimientos almacenados no aumentó y el instante de recepción original se mantuvo.

Las pruebas automatizadas complementan esta comprobación mediante escenarios de reentrega, conflicto de contenido para un mismo UUID y confirmación posterior al commit.

## 6. Resiliencia ante la indisponibilidad del backend

Se detuvo el doble HTTP del backend y se comprobaron los siguientes resultados:

| Comprobación                    | Resultado                 |
| ------------------------------- | ------------------------- |
| Liveness de auditoría           | 200 — UP                  |
| Estado de la ingesta            | 200 — UP                  |
| Estado de las consultas         | 503 — DOWN                |
| Consulta protegida del registro | 503 — BACKEND_UNAVAILABLE |
| Publicación en RabbitMQ         | Confirmada                |
| Persistencia durante la caída   | Correcta                  |
| Recuperación de las consultas   | 200 — UP                  |

El acontecimiento `019b0000-0000-7000-8000-a6d294934213` se publicó durante la indisponibilidad del backend.

Mediante una consulta directa a PostgreSQL se comprobó que existía exactamente una fila con dicho identificador antes de recuperar el backend. Tras su recuperación, el acontecimiento pudo consultarse mediante la API.

## 7. Integración con el backend real

Se configuró el microservicio de auditoría para utilizar el backend real mediante:

`BACKEND_BASE_URL=http://host.docker.internal:8080`

Se configuró la misma credencial técnica de desarrollo en ambos servicios, sin compartir la clave de firma JWT ni proporcionar acceso a la base principal desde auditoría.

El endpoint interno de salud devolvió HTTP 204 y el grupo de salud de consultas de auditoría pasó a UP cuando el backend estuvo disponible.

### 7.1. Autenticación y autorización general

Se obtuvieron JWT reales utilizando el endpoint de inicio de sesión del backend y las cuentas sintéticas del seed.

| Escenario                                  | Esperado | Obtenido |
| ------------------------------------------ | -------: | -------: |
| Administrador consulta el registro general |      200 |      200 |
| Ciudadano consulta el registro general     |      403 |      403 |
| Consulta sin token                         |      401 |      401 |

### 7.2. Autorización contextual del historial

Se utilizaron dos reportes existentes del seed principal:

- Reporte propio: `029b0000-0000-7000-8000-000000000403`.
- Reporte ajeno: `029b0000-0000-7000-8000-000000000401`.

| Escenario                                 | Esperado | Obtenido |
| ----------------------------------------- | -------: | -------: |
| Ciudadano consulta su propio reporte      |      200 |      200 |
| Ciudadano consulta un reporte ajeno       |      404 |      404 |
| Administrador consulta el primer reporte  |      200 |      200 |
| Administrador consulta el segundo reporte |      200 |      200 |

La consulta no autorizada devolvió `REPORT_NOT_FOUND`, sin revelar al solicitante si el recurso existía.

Los historiales inicialmente estaban vacíos, dado que la integración de los acontecimientos del backend principal está pendiente.

### 7.3. Proyección funcional del historial

Se publicó un acontecimiento sintético asociado a un reporte y usuario existentes en el backend real.

Identificador:

`01a23b72-806f-772f-8e31-a08e624f75af`

Acción original: `REPORT_CREATED`.

El ciudadano obtuvo:

- Tipo de acontecimiento funcional: `CREATED`.
- Resumen: «Reporte registrado.».
- Identidad autorizada del titular.
- Versión del reporte: `0`.
- Total de acontecimientos: 1.

El administrador obtuvo el acontecimiento original con sus referencias, versión de esquema e instantes de ocurrencia y recepción.

Al intentar consultar directamente ese mismo acontecimiento desde la API general de auditoría, el ciudadano recibió HTTP 403.

Ambas consultas devolvieron el mismo UUID, acreditando la correspondencia entre el acontecimiento persistido y su proyección funcional.

## 8. Script reproducible de verificación

Se ejecutó el script con PowerShell 7 y el servicio conectado al doble HTTP:

```powershell
pwsh -NoProfile -File audit-service/scripts/verify-compose.ps1
```

El script verifica:

- Acceso de los perfiles ADMIN y AUDITOR de prueba.
- Rechazo de accesos no autorizados y tokens inválidos.
- Autorización contextual del historial.
- Estado de los grupos de salud.
- Arranque de auditoría con el backend detenido.
- Ingesta de acontecimientos durante la indisponibilidad del backend.
- Rechazo seguro de consultas durante la caída.
- Recuperación de las consultas tras restaurar el backend.

Se modificó el script para generar un UUIDv7 nuevo en cada ejecución, evitando que un acontecimiento persistido anteriormente pudiera producir un falso positivo.

En la ejecución final se verificó la persistencia del acontecimiento:

`01a23b7a-a137-787c-81b9-97c984498db5`

Resultado final:

```text
PASS Compose REST, recuperación e ingesta independiente
```

## 9. Incidencias detectadas durante la verificación

Durante las primeras ejecuciones se observó un fallo no reproducido posteriormente en una prueba HTTP del cliente de identidad. La ejecución aislada y la suite completa posterior finalizaron correctamente. Se conserva como posible riesgo de estabilidad asociado a los tiempos de espera de la prueba.

También se detectó una comprobación demasiado inmediata de la métrica de mensajes sin confirmar de RabbitMQ. Se adaptó la prueba para esperar de forma acotada mediante Awaitility, conservando las aserciones de persistencia y confirmación.

El script de Docker Compose utilizaba inicialmente un UUID fijo. Se corrigió para garantizar que cada ensayo comprueba la persistencia de un acontecimiento nuevo.

Estas correcciones no modificaron la lógica de negocio del microservicio.

## 10. Limitaciones y trabajos pendientes

La primera entrega permite verificar el receptor de acontecimientos y sus interfaces de consulta, pero no completa todavía la integración funcional de auditoría en UrbanPulse.

Quedan pendientes:

- Implementación de Transactional Outbox y del publicador en el backend principal.
- Generación automática de acontecimientos a partir de operaciones reales de negocio.
- Ampliación del catálogo de acontecimientos según las funcionalidades de los DD-006 y DD-008.
- Incorporación efectiva del rol AUDITOR al modelo de identidad del backend.
- Adaptación del historial existente y retirada coordinada de la auditoría local.
- Revisión de las dependencias de `IncidentRepository.needsArchive()` y de la limpieza de cuentas.
- Adaptación del frontend y desarrollo del dashboard de auditoría.
- Pruebas de extremo a extremo con operaciones de negocio reales.
- Evaluación de rendimiento, definición de SLO y configuración del despliegue cloud.
- Separación de las credenciales de migración del proceso de ejecución en producción.

Las pruebas locales no acreditan garantías de disponibilidad o recuperación en el futuro entorno productivo.

## 11. Conclusión

Las suites automatizadas y las comprobaciones manuales realizadas finalizan satisfactoriamente.

Se ha verificado el funcionamiento independiente del microservicio, la persistencia idempotente, la recuperación ante fallos, la consulta del registro general, la proyección del historial y la delegación de autenticación y autorización en el backend real.

La indisponibilidad del backend impide las consultas protegidas, pero no la recepción y persistencia de acontecimientos previamente publicados.

Los resultados permiten considerar la primera entrega preparada para revisión por el equipo, sin dar por completados los requisitos que dependen de la segunda entrega ni por aprobado el diseño arquitectónico.

## 12. Revisión de seguridad mediante CodeQL

Durante la validación de la Pull Request #37, CodeQL detectó dos alertas de severidad alta correspondientes a la desactivación explícita de la protección CSRF en las nuevas cadenas de seguridad de auditoría.

Se eliminó dicha desactivación, manteniendo la protección predeterminada de Spring Security. No se modificaron los mecanismos de autenticación delegada, las reglas de autorización ni la cadena de seguridad original del backend.

Tras la corrección se ejecutaron nuevamente:

- 24 pruebas unitarias del microservicio.
- 25 pruebas de integración del microservicio.
- 226 pruebas unitarias y MVC del backend.
- 5 pruebas de integración de AuditAccessPostgresIT.

Resultado: 280 pruebas superadas, sin fallos, errores ni omisiones.

Estas pruebas son una reejecución parcial de las suites previamente verificadas y no incrementan el número total de pruebas distintas contabilizadas.

Queda pendiente confirmar la resolución de las alertas mediante una nueva ejecución de CodeQL.

La [verificación de la segunda entrega](verification-integration.md) documenta por separado la integración posterior y el corte V4.
