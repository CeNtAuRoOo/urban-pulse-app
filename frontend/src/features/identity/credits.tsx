import { useState } from "react";
import licenses from "@/design/licenses.json";
import { Button, Caption, Copy, Dialog, Disclosure, Group, Heading } from "@/components/ui";

export function Credits() {
  const [open, setOpen] = useState(false);
  return (
    <>
      <Button label="Créditos y licencias" icon="info" kind="quiet" onPress={() => setOpen(true)} />
      <Dialog title="Créditos y licencias" visible={open} onCancel={() => setOpen(false)}>
        {open ? (
          <Group gap={14}>
            <Copy>La marca y la ilustración del puerto de Málaga se crearon para UrbanPulse.</Copy>
            <Heading level={3}>Cartografía</Heading>
            <Copy selectable>
              Contorno simplificado de la provincia de Málaga. Unidades Administrativas, descarga del 10 de
              noviembre de 2026. CC BY 4.0, ign.es.
            </Copy>
            <Caption selectable>
              Callejero opcional © colaboradores de OpenStreetMap · openstreetmap.org/copyright
            </Caption>
            <Heading level={3}>Recursos y bibliotecas</Heading>
            {licenses.map(({ packages, text }) => (
              <Disclosure
                key={packages[0]}
                title={packages.includes("expo") ? "Expo y sus módulos" : packages.join(", ")}
              >
                {packages.includes("expo") ? <Caption selectable>{packages.join(", ")}</Caption> : null}
                <Copy selectable variant="small">
                  {text}
                </Copy>
              </Disclosure>
            ))}
          </Group>
        ) : null}
      </Dialog>
    </>
  );
}
