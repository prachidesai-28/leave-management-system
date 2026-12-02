/**
 * API client. The access token lives only in memory; the refresh token is an HttpOnly cookie
 * the browser sends to /api/v1/auth/* (never readable from JavaScript).
 */

export interface ApiErrorBody {
  code: string;
  message: string;
  status: number;
  correlationId?: string;
  fieldErrors?: { field: string; code: string; message: string }[];
  details?: Record<string, unknown>;
}

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly body: ApiErrorBody;
  constructor(body: ApiErrorBody) {
    super(body.message);
    this.status = body.status;
    this.code = body.code;
    this.body = body;
  }
}

let accessToken: string | null = null;
let onSessionLost: (() => void) | null = null;

export function setAccessToken(token: string | null) {
  accessToken = token;
}

export function onUnauthenticated(fn: () => void) {
  onSessionLost = fn;
}

export interface TokenResponse {
  accessToken: string;
  expiresIn: number;
  user: SessionUser;
}

export interface SessionUser {
  id: string;
  organizationId: string;
  employeeId: string | null;
  email: string;
  displayName: string;
  roles: string[];
  permissions: string[];
}

let sessionRefresh: Promise<TokenResponse | null> | null = null;

/**
 * Rotates the refresh cookie. Single-flight: concurrent callers share one request, because the server
 * treats a second use of an already-rotated refresh token as theft and revokes the whole session.
 */
export function refreshSession(): Promise<TokenResponse | null> {
  if (!sessionRefresh) {
    sessionRefresh = (async () => {
      const res = await fetch("/api/v1/auth/refresh", { method: "POST", credentials: "same-origin", headers: { "X-HRP-Request": "1" } });
      if (!res.ok) return null;
      const body = (await res.json()) as TokenResponse;
      accessToken = body.accessToken;
      return body;
    })().finally(() => {
      sessionRefresh = null;
    });
  }
  return sessionRefresh;
}

async function refreshOnce(): Promise<string | null> {
  return refreshSession().then((r) => r?.accessToken ?? null);
}

interface RequestOptions {
  method?: string;
  body?: unknown;
  headers?: Record<string, string>;
  form?: FormData;
  signal?: AbortSignal;
}

export async function api<T>(path: string, opts: RequestOptions = {}, retried = false): Promise<T> {
  const headers: Record<string, string> = { Accept: "application/json", ...opts.headers };
  if (accessToken) headers.Authorization = `Bearer ${accessToken}`;
  let body: BodyInit | undefined;
  if (opts.form) body = opts.form;
  else if (opts.body !== undefined) {
    headers["Content-Type"] = "application/json";
    body = JSON.stringify(opts.body);
  }
  let res: Response;
  try {
    res = await fetch(`/api/v1${path}`, { method: opts.method ?? "GET", headers, body, credentials: "same-origin", signal: opts.signal });
  } catch (e) {
    if ((e as Error).name === "AbortError") throw e;
    throw new ApiError({ code: "NETWORK_ERROR", message: "Can't reach the server. Check your connection and try again.", status: 0 });
  }
  if (res.status === 401 && !retried && !path.startsWith("/auth/login")) {
    const token = await refreshOnce();
    if (token) return api<T>(path, opts, true);
    onSessionLost?.();
  }
  if (res.status === 204) return undefined as T;
  const text = await res.text();
  const data = text ? safeJson(text) : undefined;
  if (!res.ok) {
    const err = (data as ApiErrorBody) ?? { code: "HTTP_" + res.status, message: res.statusText, status: res.status };
    throw new ApiError({ ...err, status: res.status, correlationId: err.correlationId ?? res.headers.get("X-Correlation-Id") ?? undefined });
  }
  return data as T;
}

/** Downloads a protected file (e.g. CSV export) using the in-memory token. */
export async function download(path: string, fallbackName: string) {
  const headers: Record<string, string> = {};
  if (accessToken) headers.Authorization = `Bearer ${accessToken}`;
  let res = await fetch(`/api/v1${path}`, { headers, credentials: "same-origin" });
  if (res.status === 401 && (await refreshOnce())) {
    headers.Authorization = `Bearer ${accessToken}`;
    res = await fetch(`/api/v1${path}`, { headers, credentials: "same-origin" });
  }
  if (!res.ok) {
    const data = safeJson(await res.text()) as ApiErrorBody | undefined;
    throw new ApiError(data ?? { code: "DOWNLOAD_FAILED", message: "Download failed", status: res.status });
  }
  const blob = await res.blob();
  const disposition = res.headers.get("Content-Disposition") ?? "";
  const match = /filename\*?=(?:UTF-8'')?"?([^";]+)"?/i.exec(disposition);
  const name = match?.[1] ? decodeURIComponent(match[1]) : fallbackName;
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = name;
  a.click();
  URL.revokeObjectURL(url);
}

function safeJson(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    return undefined;
  }
}

export function errorMessage(e: unknown): string {
  if (e instanceof ApiError) return e.message;
  if (e instanceof Error) return e.message;
  return "Something went wrong";
}
