import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { api } from '@/api';
import { dashboardApi, type ExportJob } from '@/api/dashboard';

export const dashboards = dashboardApi(api);

export const dashboardKeys = {
  home: ['dashboard', 'home'] as const,
  // Under the group's finance key, so any money change refreshes it too.
  group: (groupId: string) => ['finance', groupId, 'dashboard'] as const,
  exports: (groupId: string) => ['finance', groupId, 'exports'] as const,
  exportJob: (groupId: string, id: string) => ['finance', groupId, 'exports', id] as const,
  audit: (groupId: string) => ['finance', groupId, 'audit-log'] as const,
};

export const useHomeDashboard = () =>
  useQuery({ queryKey: dashboardKeys.home, queryFn: () => dashboards.home(), refetchInterval: 60_000 });

export const useGroupDashboard = (groupId: string) =>
  useQuery({ queryKey: dashboardKeys.group(groupId), queryFn: () => dashboards.group(groupId) });

export const useExports = (groupId: string) =>
  useQuery({ queryKey: dashboardKeys.exports(groupId), queryFn: () => dashboards.exports(groupId) });

/** Polls while the workbook is being built and stops once it is ready or failed. */
export const useExportJob = (groupId: string, id: string | null) =>
  useQuery({
    queryKey: dashboardKeys.exportJob(groupId, id ?? 'none'),
    queryFn: () => dashboards.exportJob(groupId, id as string),
    enabled: id != null,
    refetchInterval: (q) => (isWorking(q.state.data) ? 1_500 : false),
  });

export function isWorking(job: ExportJob | undefined | null): boolean {
  return job != null && (job.status === 'PENDING' || job.status === 'RUNNING');
}

export function useStartExport(groupId: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: () => dashboards.startExport(groupId),
    onSuccess: (job) => qc.setQueryData(dashboardKeys.exportJob(groupId, job.id), job),
    onSettled: async () => {
      await qc.invalidateQueries({ queryKey: dashboardKeys.exports(groupId), exact: true });
      await qc.invalidateQueries({ queryKey: dashboardKeys.group(groupId) });
    },
  });
}

export const useAuditLog = (groupId: string) =>
  useInfiniteQuery({
    queryKey: dashboardKeys.audit(groupId),
    queryFn: ({ pageParam }) => dashboards.auditLog(groupId, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextBefore ?? undefined,
  });
