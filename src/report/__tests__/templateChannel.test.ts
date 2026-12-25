import { comparisonChannel, hashTemplate, reportChannel } from "../templateChannel";

const mockSetReportTemplate = jest.fn();
const mockClearReportTemplate = jest.fn();
const mockSetComparisonTemplate = jest.fn();
const mockClearComparisonTemplate = jest.fn();

jest.mock("../../ExpoScreenTimeModule", () => ({
  __esModule: true,
  default: {
    setReportTemplate: (json: string) => mockSetReportTemplate(json),
    clearReportTemplate: () => mockClearReportTemplate(),
    setComparisonTemplate: (json: string) => mockSetComparisonTemplate(json),
    clearComparisonTemplate: () => mockClearComparisonTemplate(),
  },
}));

describe("templateChannel ownership", () => {
  beforeEach(() => {
    reportChannel.clear();
    comparisonChannel.clear();
    jest.clearAllMocks();
  });

  it("acquire is idempotent per owner+json (safe to call during render)", () => {
    const owner = {};
    reportChannel.acquire(owner, "A");
    reportChannel.acquire(owner, "A");
    reportChannel.acquire(owner, "A");
    expect(mockSetReportTemplate).toHaveBeenCalledTimes(1);
  });

  it("releasing a non-active owner does not clear the channel", () => {
    const first = {};
    const second = {};
    reportChannel.acquire(first, "A");
    reportChannel.acquire(second, "B");
    reportChannel.release(first);
    expect(mockClearReportTemplate).not.toHaveBeenCalled();
    expect(mockSetReportTemplate).toHaveBeenLastCalledWith("B");
  });

  it("two owners with IDENTICAL templates don't clear each other", () => {
    const first = {};
    const second = {};
    reportChannel.acquire(first, "SAME");
    reportChannel.acquire(second, "SAME");
    reportChannel.release(first);
    // second still owns the channel — no clear, no rewrite needed.
    expect(mockClearReportTemplate).not.toHaveBeenCalled();
  });

  it("releasing the active owner restores the most recent survivor", () => {
    const first = {};
    const second = {};
    reportChannel.acquire(first, "A");
    reportChannel.acquire(second, "B");
    reportChannel.release(second);
    expect(mockSetReportTemplate).toHaveBeenLastCalledWith("A");
    expect(mockClearReportTemplate).not.toHaveBeenCalled();
  });

  it("releasing the last owner clears the channel", () => {
    const owner = {};
    reportChannel.acquire(owner, "A");
    reportChannel.release(owner);
    expect(mockClearReportTemplate).toHaveBeenCalledTimes(1);
  });

  it("a comparison has a slot of its own: neither kind writes or clears the other's", () => {
    const report = {};
    const comparison = {};
    reportChannel.acquire(report, "REPORT");
    comparisonChannel.acquire(comparison, "COMPARISON");
    expect(mockSetReportTemplate.mock.calls).toEqual([["REPORT"]]);
    expect(mockSetComparisonTemplate.mock.calls).toEqual([["COMPARISON"]]);

    comparisonChannel.release(comparison);
    expect(mockClearComparisonTemplate).toHaveBeenCalledTimes(1);
    expect(mockClearReportTemplate).not.toHaveBeenCalled();
    expect(mockSetReportTemplate).toHaveBeenCalledTimes(1);
  });

  it("hashTemplate is stable and length-suffixed", () => {
    expect(hashTemplate("abc")).toBe(hashTemplate("abc"));
    expect(hashTemplate("abc")).not.toBe(hashTemplate("abd"));
    expect(hashTemplate("abc")).toMatch(/-3$/);
  });
});
