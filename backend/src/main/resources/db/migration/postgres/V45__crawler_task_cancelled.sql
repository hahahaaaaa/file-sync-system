ALTER TABLE crawler_task DROP CONSTRAINT IF EXISTS ck_crawler_task_status;
ALTER TABLE crawler_task ADD CONSTRAINT ck_crawler_task_status
  CHECK (status IN ('PENDING','RUNNING','PAUSED','SUCCESS','FAILED','CANCELLED'));

UPDATE crawler_task SET status='CANCELLED', message='任务已取消', error_message=NULL
WHERE status='FAILED' AND phase='cancelled';
