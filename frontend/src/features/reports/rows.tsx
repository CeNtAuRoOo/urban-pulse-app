import type { ReportSummary } from "@/types/operations";
import { reportHref } from "@/services/navigation";
import { day, hour, reportLabels, shortId, when } from "@/services/format";
import { c, useSize } from "@/design/tokens";
import { Caption, Copy, Group, Row } from "@/components/ui";
import { ReportBadge } from "@/components/status";
import { Column, Line, Lines } from "@/components/lines";

export function ReportRows({ items, from }: { items: ReportSummary[]; from: string }) {
  const { bodyWidth, compact } = useSize();
  const full = bodyWidth >= 800 && !from.startsWith("/incidents/");
  const wide = full && bodyWidth > 1020;
  return (
    <Lines
      header={
        full ? (
          <>
            <Column>Reporte</Column>
            {wide ? <Column width={183}>Categoría</Column> : null}
            <Column width={170}>Revisión</Column>
            <Column width={108}>Enviado</Column>
          </>
        ) : undefined
      }
    >
      {items.map((item) => (
        <Line
          key={item.reportId}
          href={reportHref(item.reportId, from)}
          label={item.title + " · " + reportLabels[item.status] + " · " + shortId(item.reportId)}
        >
          <Column>
            <Group gap={full ? 4 : 9} style={{ width: "100%" }}>
              {!full ? (
                <Row style={{ justifyContent: "space-between" }}>
                  <ReportBadge status={item.status} />
                  <Caption>{compact ? day(item.createdAt) : when(item.createdAt)}</Caption>
                </Row>
              ) : null}
              <Copy variant={full ? "button" : "subhead"} color={c.ink} numberOfLines={2}>
                {item.title}
              </Copy>
              <Caption numberOfLines={2}>
                #{shortId(item.reportId)}
                {!wide ? "  ·  " + (item.category?.name ?? "Sin categoría") : ""}
              </Caption>
            </Group>
          </Column>
          {wide ? (
            <Column width={183}>
              <Copy variant="small" numberOfLines={2}>
                {item.category?.name ?? "Sin categoría"}
              </Copy>
            </Column>
          ) : null}
          {full ? (
            <>
              <Column width={170}>
                <ReportBadge status={item.status} />
              </Column>
              <Column width={108}>
                <Copy variant="small">{day(item.createdAt)}</Copy>
                <Caption>{hour(item.createdAt)}</Caption>
              </Column>
            </>
          ) : null}
        </Line>
      ))}
    </Lines>
  );
}
