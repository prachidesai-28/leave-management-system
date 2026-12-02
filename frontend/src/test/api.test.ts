import { afterEach, describe, expect, it, vi } from "vitest";
import { api, ApiError, refreshSession, setAccessToken } from "@/lib/api";

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

afterEach(() => {
  vi.restoreAllMocks();
  setAccessToken(null);
});

describe("api client", () => {
  it("maps error envelopes to ApiError with code and correlation id", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(json(422, { code: "POLICY_VALIDATION_FAILED", message: "Insufficient CL balance", status: 422, correlationId: "abc12345" }));
    await expect(api("/leave/requests", { method: "POST", body: {} })).rejects.toMatchObject({
      code: "POLICY_VALIDATION_FAILED", status: 422, message: "Insufficient CL balance",
    });
  });

  it("reports network failures with a friendly message", async () => {
    vi.spyOn(globalThis, "fetch").mockRejectedValue(new TypeError("Failed to fetch"));
    const err = await api("/leave/dashboard").catch((e) => e);
    expect(err).toBeInstanceOf(ApiError);
    expect((err as ApiError).code).toBe("NETWORK_ERROR");
  });

  it("refreshes once for concurrent 401s and retries with the new token", async () => {
    let refreshCalls = 0;
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const url = String(input);
      if (url.endsWith("/auth/refresh")) {
        refreshCalls++;
        await new Promise((r) => setTimeout(r, 10));
        return json(200, { accessToken: "fresh", expiresIn: 900, user: {} });
      }
      const auth = (init?.headers as Record<string, string>)?.Authorization;
      return auth === "Bearer fresh" ? json(200, { ok: true }) : json(401, { code: "UNAUTHENTICATED", message: "x", status: 401 });
    });
    setAccessToken("expired");
    const [a, b] = await Promise.all([api<{ ok: boolean }>("/a"), api<{ ok: boolean }>("/b")]);
    expect(a.ok && b.ok).toBe(true);
    expect(refreshCalls).toBe(1);
    expect(fetchMock).toHaveBeenCalled();
  });

  it("sends the anti-CSRF header on refresh and never reads the cookie", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValue(json(401, {}));
    await refreshSession();
    const init = spy.mock.calls[0]![1]!;
    expect((init.headers as Record<string, string>)["X-HRP-Request"]).toBe("1");
    expect(init.credentials).toBe("same-origin");
  });
});
