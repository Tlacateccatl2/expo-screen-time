import * as fs from "fs";
import * as path from "path";

// Every field of `ScreenTimeCapabilities` must be answered by both
// `getCapabilities()` implementations, or a field added on one platform reads
// `undefined` on the other. A cheap regex over the sources, like
// nativeApiParity.test.ts.

const ROOT = path.resolve(__dirname, "..", "..");
const read = (rel: string) => fs.readFileSync(path.join(ROOT, rel), "utf8");

function capabilityFields(): string[] {
  const types = read("src/ExpoScreenTime.types.ts");
  const start = types.indexOf("export type ScreenTimeCapabilities = {");
  expect(start).toBeGreaterThanOrEqual(0);
  const end = types.indexOf("\n};", start);
  const body = types.slice(start, end);
  // Top-level fields only: two spaces of indent.
  return [...body.matchAll(/^ {2}(\w+):/gm)].map((m) => m[1]);
}

describe("getCapabilities parity", () => {
  const fields = capabilityFields();

  it("finds the fields", () => {
    expect(fields).toEqual(expect.arrayContaining(["blocking", "webDomainBlocking", "adultWebFilter", "installedAppMatching", "limits"]));
  });

  it.each(fields)("iOS answers %s, before and after iOS 16", (field) => {
    const swift = read("ios/ExpoScreenTimeModule.swift");
    const body = swift.slice(swift.indexOf("private func capabilities()"));
    const answers = body.match(new RegExp(`"${field}":`, "g")) ?? [];
    expect(answers.length).toBeGreaterThanOrEqual(2);
  });

  it.each(fields)("Android answers %s", (field) => {
    const kotlin = read("android/src/main/java/expo/modules/screentime/ExpoScreenTimeModule.kt");
    expect(kotlin).toContain(`"${field}" to`);
  });
});
