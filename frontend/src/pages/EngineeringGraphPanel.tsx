import { Alert, Button, Card, Descriptions, Empty, Space, Spin, Tag, Typography } from 'antd'
import { useMutation, useQuery } from '@tanstack/react-query'
import { api } from '../api/client'
import { useAuth } from '../auth/AuthProvider'

type Version = {
  snapshot: string; revision: string; contentHash: string; schemaHash: string
  nodes: number; edges: number; observedAt: string
}
type GraphStatus = {
  startup: string
  sync: { state: string; job: string; reason: string; added: number; modified: number; removed: number; noOp: boolean }
  snapshots: { current: Version | null; previous: Version | null; stale: boolean }
  stale: boolean; sourceChanged: boolean; persistenceEnabled: boolean; retryAvailable: boolean
  lastSuccessEpoch: number; catalogObservedEpoch: number; catalogFacts: number | null; catalogEdges: number | null
  publicationAllowed: false
  manifestState?: string; manifestReason?: string; manifestRevision?: string
  persistenceState?: string; localPublicationAllowed?: boolean
}
const base = '/api/v1/admin/operations/engineering'
const time = (epoch: number) => epoch ? new Date(epoch * 1000).toLocaleString('fa-IR') : '—'

export function EngineeringGraphPanel() {
  const { hasPermission } = useAuth()
  const query = useQuery({
    queryKey: ['ukg-engineering-status'],
    queryFn: () => api<GraphStatus>(base + '/status'),
    refetchInterval: 30000, refetchIntervalInBackground: false, refetchOnWindowFocus: false, retry: false,
  })
  const retry = useMutation({
    mutationFn: () => api<{ queued: boolean }>(base + '/retry', { method: 'POST' }),
    onSettled: () => { void query.refetch() },
  })
  if (query.isPending) return <Card><Spin/> <Typography.Text>در حال دریافت وضعیت گراف</Typography.Text></Card>
  if (query.isError) return <Alert showIcon type="warning" message="وضعیت گراف مهندسی در دسترس نیست"
    description="ممکن است قابلیت در این محیط غیرفعال باشد یا دسترسی کافی نداشته باشید."
    action={<Button onClick={() => void query.refetch()}>بارگذاری مجدد</Button>}/>
  const status = query.data
  const snapshot = status.snapshots.current
  return <Space direction="vertical" size="middle" style={{ width: '100%' }} dir="rtl">
    <Card title="گراف مهندسی — پیش‌نویس" extra={<Space>
      <Button loading={query.isFetching} onClick={() => void query.refetch()}>بازخوانی وضعیت</Button>
      {hasPermission('USER_MANAGE') && <Button disabled={!status.retryAvailable} loading={retry.isPending}
        onClick={() => retry.mutate()}>درخواست همگام‌سازی</Button>}
    </Space>}>
      <Space wrap>
        <Tag color={status.stale ? 'orange' : 'green'}>{status.stale ? 'قدیمی یا ناقص' : 'به‌روز در محدوده پیش‌نویس'}</Tag>
        <Tag color={status.localPublicationAllowed ? 'green' : 'gold'}>{status.localPublicationAllowed ? 'دانش مهندسی محلی تأییدشده' : 'انتشار دانش غیرفعال'}</Tag>
        <Tag color={status.persistenceState === 'ACTIVE' ? 'green' : 'orange'}>Neo4j: {status.persistenceState ?? (status.persistenceEnabled ? 'CONFIGURED' : 'DISABLED')}</Tag>
      </Space>
      {retry.isError && <Alert showIcon type="warning" message="درخواست پذیرفته نشد؛ وضعیت یا دسترسی را بررسی کنید."/>}
      {retry.isSuccess && <Alert showIcon type="info" message="درخواست پذیرفته شد؛ نتیجه از وضعیت همگام‌سازی مشخص می‌شود."/>}
      <Descriptions column={1} size="small">
        <Descriptions.Item label="راه‌اندازی / زمان‌بند">{status.startup}</Descriptions.Item>
        <Descriptions.Item label="اعتبارسنجی Manifest">{status.manifestState ?? 'UNKNOWN'} / {status.manifestReason ?? 'UNKNOWN'}</Descriptions.Item>
        <Descriptions.Item label="Revision فایل Manifest">{status.manifestRevision || '—'}</Descriptions.Item>
        <Descriptions.Item label="آخرین اجرا">{status.sync.state} / {status.sync.reason}</Descriptions.Item>
        <Descriptions.Item label="آخرین موفقیت">{time(status.lastSuccessEpoch)}</Descriptions.Item>
        <Descriptions.Item label="شناسه اجرا"><Typography.Text code>{status.sync.job || '—'}</Typography.Text></Descriptions.Item>
        <Descriptions.Item label="تغییرات Fact">{status.sync.added} افزوده، {status.sync.modified} اصلاح، {status.sync.removed} حذف</Descriptions.Item>
        <Descriptions.Item label="تغییر سورس توسعه">{status.sourceChanged ? 'شناسایی شد؛ نیازمند Build معتبر جدید' : 'تغییر گزارش نشده'}</Descriptions.Item>
        <Descriptions.Item label="آخرین مشاهده PostgreSQL">{time(status.catalogObservedEpoch)}</Descriptions.Item>
        <Descriptions.Item label="مشاهده متادیتا (نه گراف منتشرشده)">{status.catalogFacts ?? '—'} / {status.catalogEdges ?? '—'}</Descriptions.Item>
      </Descriptions>
    </Card>
    <Card title="Snapshot معتبر موجود">
      {!snapshot ? <Empty description="هنوز Snapshot تأییدشده برای پیش‌نویس در این اجرای برنامه موجود نیست"/> :
        <Descriptions column={1} size="small">
          <Descriptions.Item label="Revision"><Typography.Text copyable code>{snapshot.revision}</Typography.Text></Descriptions.Item>
          <Descriptions.Item label="Snapshot"><Typography.Text copyable code style={{ overflowWrap: 'anywhere' }}>{snapshot.snapshot}</Typography.Text></Descriptions.Item>
          <Descriptions.Item label="اثر انگشت کاتالوگ"><Typography.Text copyable code style={{ overflowWrap: 'anywhere' }}>{snapshot.schemaHash}</Typography.Text></Descriptions.Item>
          <Descriptions.Item label="گره‌ها / یال‌ها">{snapshot.nodes} / {snapshot.edges}</Descriptions.Item>
          <Descriptions.Item label="نسخه قبلی">{status.snapshots.previous?.snapshot ?? '—'}</Descriptions.Item>
        </Descriptions>}
      <Alert type="info" showIcon message="پیش‌نویس برای تحلیل مهندسی است؛ نبود شواهد به معنی نبود اثر نیست."/>
    </Card>
  </Space>
}
