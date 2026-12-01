import { useCallback, useEffect, useRef, useState } from "react";
import { permissionRequest, type PermissionSnapshot } from "../permissions";

export function usePermissionSnapshot() {
  const [snapshot, setSnapshot] = useState<PermissionSnapshot | null>(null);
  const [loadError, setLoadError] = useState("");
  const [refreshing, setRefreshing] = useState(false);
  const loadNumber = useRef(0);
  const load = useCallback(async () => {
    // 只接收最近一次刷新，防止较慢的旧请求覆盖保存后的权限快照。
    const number = ++loadNumber.current;
    setRefreshing(true);
    setLoadError("");
    try {
      const data = await permissionRequest<PermissionSnapshot>();
      if (number === loadNumber.current) setSnapshot(data);
    } catch (error) {
      if (number === loadNumber.current) setLoadError((error as Error).message);
    } finally {
      if (number === loadNumber.current) setRefreshing(false);
    }
  }, []);
  useEffect(() => {
    void load();
    return () => {
      loadNumber.current++;
    };
  }, [load]);
  return { snapshot, loadError, refreshing, load };
}
