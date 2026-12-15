# Inspect DynamoDB Local

Use these PowerShell commands to check the local `jobs` table.

> **At a glance**
> - **Table:** `jobs`
> - **Endpoint:** `http://dynamodb-local:8000` inside Docker
> - **Credentials:** dummy values only; no AWS account is used
> - **CLI:** pinned AWS CLI v2.43.4 image for repeatable checks

## Before you start

- Start Docker Desktop.
- From the backend repository root, start the local dependencies if needed:

  ```powershell
  .\local\setup.ps1
  ```

- Run the following commands in the same PowerShell window.

## Set up the AWS CLI command

Define these values once:

```powershell
$awsCliImage = 'amazon/aws-cli@sha256:5fd62223d23c67e52e126f203861ff79c77c53522db4fabf02c6afeee92b96c0'
$dockerPrefix = @(
  'run', '--rm', '--network', 'async-file-processor-local',
  '-e', 'AWS_ACCESS_KEY_ID=test',
  '-e', 'AWS_SECRET_ACCESS_KEY=test',
  '-e', 'AWS_DEFAULT_REGION=eu-central-1'
)
$dynamoEndpoint = 'http://dynamodb-local:8000'
```

## Common checks

| What you want to check | Command |
|---|---|
| Confirm the `jobs` table exists | `list-tables` |
| See up to 20 job summaries | `scan` |
| Inspect one complete job record | `get-item` |

### Confirm the table exists

```powershell
docker @dockerPrefix $awsCliImage dynamodb list-tables `
  --endpoint-url $dynamoEndpoint
```

### View job summaries

```powershell
docker @dockerPrefix $awsCliImage dynamodb scan `
  --endpoint-url $dynamoEndpoint `
  --table-name jobs `
  --consistent-read `
  --max-items 20 `
  --query 'Items[?fileName.S].{jobId:jobId.S,fileName:fileName.S,status:status.S}' `
  --output table
```

The scan checks up to 20 table items and displays job records only. Remove `--max-items 20` to scan all jobs.

### Inspect one job

Replace the example ID with the `jobId` you want to inspect:

```powershell
$jobId = '0c09578a-a0ba-4ea5-b4e3-31a157611094'
$key = '{"PK":{"S":"JOB#' + $jobId + '"},"SK":{"S":"METADATA"}}'

docker @dockerPrefix $awsCliImage dynamodb get-item `
  --endpoint-url $dynamoEndpoint `
  --table-name jobs `
  --consistent-read `
  --key $key `
  --output json
```

The full record includes attributes such as `status`, `fileName`, `resultJson`, and `idempotencyKey` when present.
