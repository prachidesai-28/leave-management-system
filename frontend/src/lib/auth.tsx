import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { api, onUnauthenticated, refreshSession, setAccessToken, type SessionUser, type TokenResponse } from "./api";

interface AuthState {
  user: SessionUser | null;
  status: "loading" | "authenticated" | "anonymous";
  login: (email: string, password: string) => Promise<void>;
  logout: () => Promise<void>;
  can: (...permissions: string[]) => boolean;
}

const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<SessionUser | null>(null);
  const [status, setStatus] = useState<AuthState["status"]>("loading");
  const qc = useQueryClient();

  useEffect(() => {
    onUnauthenticated(() => {
      setAccessToken(null);
      setUser(null);
      setStatus("anonymous");
      qc.clear();
    });
    refreshSession()
      .then((r) => {
        if (r) {
          setUser(r.user);
          setStatus("authenticated");
        } else setStatus("anonymous");
      })
      .catch(() => setStatus("anonymous"));
  }, [qc]);

  const login = useCallback(async (email: string, password: string) => {
    const r = await api<TokenResponse>("/auth/login", { method: "POST", body: { email, password } });
    setAccessToken(r.accessToken);
    qc.clear();
    setUser(r.user);
    setStatus("authenticated");
  }, [qc]);

  const logout = useCallback(async () => {
    try {
      await fetch("/api/v1/auth/logout", { method: "POST", credentials: "same-origin", headers: { "X-HRP-Request": "1" } });
    } finally {
      setAccessToken(null);
      setUser(null);
      setStatus("anonymous");
      qc.clear();
    }
  }, [qc]);

  const can = useCallback((...perms: string[]) => !!user && perms.some((p) => user.permissions.includes(p)), [user]);

  const value = useMemo(() => ({ user, status, login, logout, can }), [user, status, login, logout, can]);
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error("useAuth outside AuthProvider");
  return ctx;
}
