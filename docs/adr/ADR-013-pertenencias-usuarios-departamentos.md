## Título

ADR-013: Gestión de pertenencias de usuarios a departamentos

## Estado

Aceptado

## Fecha

2026-11-03 (ampliación aprobada el 04/11/2026).

## Ámbito

Gestión de pertenencias de usuarios a departamentos

## Contexto

Las responsabilidades del mismo usuario varían por departamento y por período.

## Opciones consideradas

Eliminar al finalizar pierde el historial. Reactivar la misma fila sobrescribe el período previo. Los roles globales solos no expresan el departamento.

## Decisión

Una fila por período de pertenencia, con usuario, departamento y rol departamental. La baja fija left_at y el reingreso abre otra fila. Un índice único parcial impide dos altas activas iguales.

La consulta utiliza el departamento asignado en ese momento, su actividad y left_at nulo. La baja de coordinación y la repriorización se serializan mediante la fila del usuario. El historial de pertenencia conserva las fechas sin prolongar el permiso.

Por ejemplo, una técnica de Parques participa en Riego y Jardines. Si la coordinación la retira de Riego, conserva Jardines y el permiso técnico de Parques. Si ADMIN revoca el episodio cuando ambas adscripciones siguen vigentes, terminan simultáneamente. La desactivación de cuenta mantiene abiertos los episodios y suspende la elegibilidad. El reingreso abre otro episodio sin recuperar adscripciones antiguas.

Una baja ordinaria que dejaría un trabajo individual o colectivo sin ejecutor devuelve 409. Antes hay que redistribuirlo, retirarlo o incorporar un relevo al equipo. La desactivación urgente de la cuenta retira de forma atómica los trabajos sin relevo según [ADR-012](ADR-012-gestion-usuarios-perfiles-y-administracion.md).

## Consecuencias

Se preservan concurrencia, adscripciones simultáneas e historia. Las altas requieren usuario activo y verificado y departamento activo. El titular y ADMIN consultan los episodios por cursor en [recursos propios](../api/README.md#identidad-y-permisos). Cada terminación utiliza el identificador de la adscripción o del episodio correspondiente. La reapertura requiere un nuevo canje y respeta la última fecha de baja. [Dominio](../domain-model.md).
