import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

const read = file => readFileSync(new URL("../../" + file, import.meta.url), "utf8").replaceAll("\r\n", "\n");

test("Las distribuciones independientes incluyen la licencia del código propio", () => {
  const license = read("LICENSE");
  for (const file of ["backend/src/main/resources/META-INF/LICENSE",
    "audit-service/src/main/resources/META-INF/LICENSE", "urban-context-service/LICENSE"]) {
    assert.equal(read(file), license, file);
  }
});
