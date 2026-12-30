# Asynchronous File Processing System

> **In brief:** Upload a supported file, process it asynchronously, and follow its job status and results in the browser.
>
> **Project status:** Reference implementation for small files, not a production-ready public upload service.

## Highlights

| Feature | Summary |
|---|---|
| File uploads | CSV, JSON, JSON Lines, and text files up to 9 MiB |
| Asynchronous processing | S3 events invoke a Java 25 Lambda processor |
| Job tracking | Spring Boot API and Angular UI report `PENDING`, `PROCESSING`, `DONE`, or `FAILED` |
| Safe upload retries | The UI sends `X-Idempotency-Key` and reuses it when retrying the same selected file |
| AWS deployment | API runs on ECS Fargate; the prerendered Angular UI is served from private S3 through CloudFront |
| Local development | Docker runs S3Mock and DynamoDB Local; no AWS account is needed |

## Architecture

![Java architecture diagram](docs/java-architecture.drawio.png)

| Component | Role |
|---|---|
| Angular static UI | Uploads files and polls for job status |
| Spring Boot API | Validates uploads, stores files and job records, and serves job status |
| Amazon S3 | Stores uploaded files and emits object-created events |
| Amazon DynamoDB | Stores job status, results, retry metadata, and idempotency mappings |
| Java Lambda | Processes files asynchronously |
| Amazon SQS | Receives exhausted processing failures for handling |
| ECS Fargate and ALB | Host the API; CloudFront serves static UI assets and proxies API paths |

CloudFront serves the static UI from a private S3 bucket and routes `/files` and `/jobs` through HTTPS to the API ALB. The UI and API use the same browser origin. An HTTP API Gateway can optionally proxy to the ALB.

- Editable diagram: [architecture.dot](docs/architecture.dot)
- Text architecture and component diagrams: [architecture-diagram.md](.github/modernize/assessment/engines/facts/architecture-diagram.md)
- Design rationale and alternatives: [design_decision.md](design_decision.md)
- Terraform deployment instructions: [infrastructure/terraform/README.md](infrastructure/terraform/README.md)

## API at a glance

| Method and path | Request | Response |
|---|---|---|
| `POST /files` | Multipart form with a `file`; optional `X-Idempotency-Key` | `jobId`, initial `status`, and `correlationId` |
| `GET /jobs/{jobId}` | Job ID in the path | Current status, result, and optional error |

Example upload response:

```json
{
  "jobId": "generated-uuid",
  "status": "PENDING",
  "correlationId": "request-correlation-id"
}
```

The upload response reports the initial state. The UI immediately fetches the latest job and then polls every three seconds until the job is `DONE` or `FAILED`.

### Upload rules

| Format | Accepted content |
|---|---|
| CSV | First row is the header; data rows are summarized using the `amount` column |
| JSON | One object or an array of objects; each valid record has a numeric `id` and textual `name` |
| JSON Lines | One JSON record per line, with a numeric `id` and textual `name` |
| Text | Unicode letter and digit tokens; results include the word count and up to five frequent tokens |

- Files must be non-empty, UTF-8, and no larger than **9 MiB**. A UTF-8 BOM is not normalized.
- File extensions are checked case-insensitively. Supported extensions are `.csv`, `.json`, `.jsonl`, and `.txt`.
- The server validates file names, MIME types, and content. Browser checks are only a convenience.
- Invalid records may be counted in the result; malformed file content fails the job.
- The Spring multipart limit is 10 MiB. The optional API Gateway has a 10 MB payload quota.

### Idempotency and safe retries

> **The key identifies a logical upload, not the file contents.**

- Concurrent requests with the same `X-Idempotency-Key` create one job.
- Reusing a key returns the existing job and does not upload or compare the new file. Do not reuse a key for a different upload.
- The UI generates a key for the selected file and reuses it after a request error. Selecting another file or completing the upload starts a new key.
- `X-Idempotency-Key` is limited to 200 characters.
- The key is held in browser memory; reloading the page starts a new logical upload.
- Failed jobs retain their key. Use a new key for a new attempt.
- Job and idempotency rows expire after the configured retention window, 30 days by default. The raw key is retained until its row expires; **never use a secret as an idempotency key**.

### Status, errors, and correlation

- Job statuses: `PENDING`, `PROCESSING`, `DONE`, and `FAILED`.
- `result` and `errorMessage` can be `null` or omitted while processing.
- Unknown job IDs return `404`; validation errors return `400`; oversized requests return `413`.
- Unexpected API errors return a generic `500` message.
- The API accepts `X-Correlation-Id` or generates one, and returns a correlation ID with the upload response.
- Configure `APP_CORS_ALLOWED_ORIGIN` to the exact browser origin when the UI and API use different origins. CORS is **not** API authentication.

## Processing and failure handling

1. The API creates a `PENDING` job, stores the file in S3, and returns the job ID.
2. S3 notifies the processor Lambda that an object was created.
3. The processor conditionally claims the job and changes it to `PROCESSING`. Duplicate events cannot claim an active or completed job.
4. The Lambda has a 60-second timeout and a 70-second processing lease. An expired lease can be reclaimed.
5. Lambda retries a failed asynchronous invocation twice after the initial attempt, with an event age limit of one hour.
6. Exhausted failures go to an SQS failure destination. A failure-handler Lambda marks eligible jobs `FAILED`; repeated handler failures move to a separate DLQ.

The API persists the job before writing the S3 object so the processor can find it. Cleanup after upload errors is best-effort; an ambiguous network failure may leave an object behind.

## Data, security, and retention

| Resource | Configuration and limits |
|---|---|
| DynamoDB | Single-table design; job key is `PK=JOB#{jobId}`, `SK=METADATA`. Includes transactional idempotency mappings, on-demand billing, point-in-time recovery, and 30-day TTL by default. |
| S3 | Blocks public access, requires TLS, uses AES-256 encryption, enables versioning, expires current objects after 30 days, and expires noncurrent versions after seven days by default. |
| CloudWatch Logs | Lambda log groups retain logs for 14 days. The API and Lambdas emit structured logs with correlation IDs where available. |
| CloudWatch alarms | Covers Lambda errors, duration and throttles, visible SQS messages, and failure-queue age. SNS notifications require an existing topic; dashboards are not provisioned. |
| ALB access logs | Stored in a private encrypted S3 bucket and expired after 30 days. |
| API access | No authentication, authorization, rate limiting, or WAF is configured. Do not expose the API publicly without adding appropriate access controls. |

## Design choices

| Choice | Benefit | Trade-off |
|---|---|---|
| Direct multipart upload through the API | Simple one-request browser flow with server-side validation | API bandwidth and memory are on the upload path; capped at 9 MiB |
| S3 events and Lambda | Uploads do not wait for processing; retries are independent | Delivery is at least once, so the processor uses conditional claims and leases |
| DynamoDB single table | Strongly consistent job lookups and atomic idempotency creation | Less relational; records and keys have no automatic expiration |
| In-memory file processing | Simple processing for small files | Not designed for large files or high-throughput workloads |
| ECS Fargate for API, S3/CloudFront for UI, Lambda for processing | Managed compute and static edge delivery | ALB, NAT gateway, and CloudFront incur ongoing charges |

## Run locally

Follow these steps in Windows PowerShell. Keep the worker, API, and UI running in separate terminal windows.

> **Local services:** S3Mock and DynamoDB Local only. Local deployment does not run LocalStack or mock API Gateway, ALB, or SNS.

### Step 1: Start Docker Desktop

Start Docker Desktop, make sure it is using Linux containers, and verify the engine:

```powershell
docker info --format 'Docker engine: {{.ServerVersion}}'
```

### Step 2: Start local dependencies and build the worker

From the backend repository root, run:

```powershell
.\local\setup.ps1
```

Wait for `Local services are ready.` The script starts S3Mock and DynamoDB Local, creates the local bucket and `jobs` table if needed, and builds the worker artifact. Docker Compose must be available beside the Docker CLI.

### Step 3: Start the local event worker

In a second PowerShell window at the backend repository root:

```powershell
$env:AWS_ACCESS_KEY_ID = 'test'
$env:AWS_SECRET_ACCESS_KEY = 'test'
$env:AWS_REGION = 'eu-central-1'
$env:JOBS_TABLE_NAME = 'jobs'
$env:DYNAMODB_ENDPOINT = 'http://localhost:8000'
$env:S3_ENDPOINT = 'http://localhost:9090'
$env:LOCAL_PROCESSOR_PORT = '9001'
java -cp processor-lambda\target\processor-lambda-1.0.0-SNAPSHOT-local.jar com.aig.fileprocessor.lambda.LocalS3EventServer
```

Leave this window open while testing. The local event queue is in memory.
The local event endpoint accepts request bodies up to 1 MiB and at most 100 records per event.

### Step 4: Build and start the API

In a third PowerShell window at the backend repository root:

```powershell
$env:AWS_ACCESS_KEY_ID = 'test'
$env:AWS_SECRET_ACCESS_KEY = 'test'
mvn -pl api-service -am -DskipTests install
mvn -f api-service\pom.xml spring-boot:run '-Dspring-boot.run.profiles=local'
```

The API listens on `http://localhost:8080`.
The `local` Spring profile supplies the local S3 bucket and DynamoDB table and enables Swagger/OpenAPI. Other profiles require `APP_S3_BUCKET` and `APP_DYNAMODB_TABLE_NAME`; the API fails during startup if either value is missing. Production logging is INFO for application code and WARN for the AWS SDK.

### Step 5: Start the Angular UI

In another PowerShell window at the UI repository root:

```powershell
npm install
npm start
```

The UI listens on `http://localhost:4200`; the Angular development-server proxy forwards `/files` and `/jobs` to `http://localhost:8080`.

### Step 6: Verify the stack and upload a sample

Confirm the API and UI respond:

```powershell
Invoke-RestMethod http://localhost:8080/actuator/health
(Invoke-WebRequest http://localhost:4200).StatusCode
```

Open `http://localhost:4200`, choose `api-service\src\test\resources\sample.txt` from the backend repository, and select **Upload and process**. The UI should track the new job automatically and display `DONE` with the text-processing result.

In local mode, S3Mock cannot send bucket notifications. Instead, the API sends an S3-shaped event to the local worker, which invokes the same `FileProcessingLambda` handler used in AWS. Dummy credentials are used locally; no real AWS credentials or account are required.

To inspect local job records, see the [DynamoDB Local checks](localtest.md).

### Step 7: Stop the local stack

Press `Ctrl+C` in the UI, API, and worker windows. From the backend repository root, stop the Docker dependencies:

```powershell
docker stop fileprocessor-s3mock fileprocessor-dynamodb-local
```

The containers use disposable storage. Run `.\local\setup.ps1` again to start them and recreate the bucket and table.

## AWS deployment

Terraform uses separate roots and state keys for shared storage, processing, and web services.

| Module | AWS deployment target | Purpose |
|---|---|---|
| `async-file-processor` | Maven reactor only | Aggregates modules for builds |
| `common` | Shared Maven JAR | Used by the API and processor |
| `api-service` | ECS Fargate | Spring API; uses S3 and DynamoDB |
| `fileprocessor-ui` | Private S3 and CloudFront | Prerendered static UI with same-origin API path routing |
| `processor-lambda` | AWS Lambda, Java 25 | Processes S3 events; routes exhausted failures to SQS |
| `failure-handler-lambda` | AWS Lambda, Java 25 | Marks jobs failed after processor retries are exhausted |
| `lambda-common` | Maven library | Shared Lambda-specific DynamoDB repository behavior |
| `lambda-layer` | Lambda Layer | Packages shared Java runtime dependencies under `java/lib` |

The API runs in a private ECS Fargate task behind a public HTTPS ALB. CloudFront serves the static UI from a private S3 bucket and forwards `/files` and `/jobs` to the ALB over HTTPS. This retains same-origin browser requests without a UI container.

### Deployment prerequisites and limits

- Terraform **1.10 or later**, Docker, AWS CLI, JDK 25, Maven, Node.js, and npm.
- AWS credentials with permission to deploy the resources. Use the same account and region for all Terraform roots.
- A regional ACM certificate for the API origin hostname and a separate `us-east-1` ACM certificate for the CloudFront UI hostname are required when deploying the full stack.
- The API root creates the API ECR repository. ECS, VPC, and ALB creation are opt-in; enabling the UI CDN requires the API service.
- GitHub Actions validates builds/tests and dependency vulnerabilities; deployment itself remains operator-run and has no automated promotion or rollback workflow. One task per enabled service and one shared NAT gateway are the defaults. This is not an autoscaling or AZ-resilient configuration.
- ALB, NAT gateway, and CloudFront charges continue while deployed; the static UI does not require an always-running Fargate task.
- The optional API Gateway HTTP API proxies to the ALB origin. It has a 10 MB payload quota and 30-second integration timeout; see [AWS HTTP API quotas](https://docs.aws.amazon.com/apigateway/latest/developerguide/http-api-quotas.html).

See the [Terraform deployment guide](infrastructure/terraform/README.md) for bootstrap, deployment, monitoring, notifications, and teardown.

## Validate

From the backend repository root:

```powershell
mvn test
terraform -chdir=infrastructure\terraform\bootstrap fmt -check
terraform -chdir=infrastructure\terraform\shared fmt -check
terraform -chdir=infrastructure\terraform\processor fmt -check
terraform -chdir=infrastructure\terraform\api fmt -check
```

From the UI repository:

```powershell
npm run build
npm test -- --watch=false
docker build -t fileprocessor-ui:local .
```

These checks do not replace an end-to-end test against a deployed AWS environment.
