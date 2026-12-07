import { useEffect, useState } from 'react';
import { fetchClients } from '../../api/clients';
import { fetchTodayWorklist } from '../../api/worklist';

/**
 * Сводные счётчики для полосы статистики и вкладок реестра. Берём totalElements у запросов
 * с size=1 — отдельного эндпоинта агрегатов у бэкенда нет. Ошибка не критична: счётчики просто
 * не показываются.
 */
export default function useRegistryStats(userId) {
  const [stats, setStats] = useState(null);

  useEffect(() => {
    let cancelled = false;
    Promise.all([
      fetchClients({ size: 1 }),
      fetchClients({ size: 1, unassigned: true }),
      userId != null ? fetchClients({ size: 1, assigneeId: userId }) : Promise.resolve(null),
      fetchTodayWorklist({ size: 1 }),
    ])
      .then(([all, free, mine, today]) => {
        if (cancelled) return;
        setStats({
          total: all.totalElements,
          free: free.totalElements,
          mine: mine ? mine.totalElements : null,
          today: today.totalElements,
        });
      })
      .catch(() => {
        // счётчики вторичны — реестр работает и без них
      });
    return () => {
      cancelled = true;
    };
  }, [userId]);

  return stats;
}
