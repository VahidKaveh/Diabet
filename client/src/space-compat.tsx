import React from "react";
import { QueryClient } from "@tanstack/react-query";

export const spaceQueryClient = new QueryClient({
  defaultOptions: {
    queries: {
      retry: 1,
      refetchOnWindowFocus: false,
    },
  },
});

export type ApiRequest<T, K extends keyof T> = T[K] extends (args: infer A) => any ? A : any;
export type ApiResponse<T, K extends keyof T> = T[K] extends (args: any) => Promise<infer R> ? R : any;

export function createActionClient<T = any>(opts?: { endpoint?: string; fetch?: typeof fetch }) {
  const fetchFn = opts?.fetch ?? fetch;
  const endpoint = opts?.endpoint ?? "./actions";
  return new Proxy({} as any, {
    get(_target, prop: string) {
      return async (args: any) => {
        const res = await fetchFn(endpoint, {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ action: prop, args }),
        });
        const json = await res.json();
        return json?.data ?? json;
      };
    },
  });
}

export function actionFields<T = any>(): any {
  function makeProxy(prefix = ""): any {
    return new Proxy(
      { name: prefix, id: prefix ? `field-${prefix.replace(/\./g, "-")}` : undefined },
      {
        get(_target, prop: string) {
          if (prop === "name") return prefix;
          if (prop === "id") return prefix ? `field-${prefix.replace(/\./g, "-")}` : undefined;
          return makeProxy(prefix ? `${prefix}.${prop}` : prop);
        },
      }
    );
  }
  return makeProxy();
}

export function SafeAreaTopScrim({ backgroundColor = "var(--bg)" }: { backgroundColor?: string }) {
  return (
    <div
      style={{
        height: "env(safe-area-inset-top, 0px)",
        backgroundColor,
        width: "100%",
        position: "sticky",
        top: 0,
        zIndex: 50,
      }}
      aria-hidden="true"
    />
  );
}
