# Java Backend Design Decisions

## Status and scope

This document records the significant architecture, packaging, infrastructure, and operational decisions for the Java implementation of the asynchronous file processor. It describes the implementation as it exists now, including deliberate compromises. It is not a claim that the system is production-ready without additional security, availability, retention, and operational work.

The Java implementation is paired with the Angular SSR UI in `fileprocessor-ui`. The Node.js project provides a behavior-compatible alternative backend and retains its own design record.

## Architecture summary

```text
Browser
  |
  v
Application Load Balancer
  |-- /files, /jobs --> Spring Boot API on ECS Fargate
  `-- other paths ----> Angular SSR UI on ECS Fargate

Spring Boot API --> S3 uploads bucket
      |             |
      |             `--> S3 ObjectCreated event
      |                         |
      |                         v
      |                    Processor Lambda
      `--> DynamoDB jobs table <-- Failure-handler Lambda
                                      ^
                                      |
                             SQS failure queue
                                      ^
                             async Lambda failure destination

Failure-handler queue --> redrive after 5 receives --> handler DLQ
```

API Gateway is optional. It can proxy an existing HTTPS origin but is not required by the normal ALB/browser flow.

## Decision summary

| Area | Decision | Main reason | Main trade-off |
|---|---|---|---|
| Synchronous API | Spring Boot 3.5 on ECS Fargate | Long-lived HTTP container, framework ecosystem, familiar deployment model | Runs continuously and incurs compute/network cost |
| UI hosting | Angular SSR on a separate Fargate service | Preserves SSR and keeps UI/API ownership and releases independent | Requires a second image and container service |
| Request routing | One public ALB for UI and API | Same-origin browser requests and one TLS/ingress endpoint | ALB is an always-on cost; HTTP is redirected to HTTPS |
| Upload storage | Amazon S3 | Durable object storage and native object-created notifications | At-least-once event delivery requires idempotent processing |
| Job storage | DynamoDB single table | Low operational overhead, predictable key access, atomic transactions | Different items share one table; retention is enforced asynchronously by TTL |
| File processing | Lambda rather than ECS | Event-driven workload with intermittent invocation and managed retry support | Cold starts and Lambda execution/package limits |
| Failure terminalization | Second Lambda consuming SQS | Separates failure-state updates from file processing | More IAM, code, queue, and operational surfaces |
| Java packaging | Separate thin handler JARs plus one shared dependency Layer | Independent deployment artifacts without duplicating dependencies | More Maven/Terraform modules and Layer version coordination |
| Infrastructure | Terraform split across four roots | Independent ownership and blast-radius boundaries | More state/backend coordination |
| Container network | ECS tasks in private subnets through one NAT gateway | No public task IPs; simple outbound access | NAT and IPv4 costs; one NAT gateway is not AZ resilient |

## 1. Use S3 for uploaded file content

### Decision

The API validates the multipart upload and writes the file to an S3 bucket. The API stores metadata and processing results in DynamoDB, not in S3.

### Rationale

- S3 is designed for durable, independently retrievable binary/object payloads.
- S3 object-created events provide a simple asynchronous trigger without the API waiting for processing.
- Keeping files out of DynamoDB avoids item-size and read-cost problems.
- The upload is private: public access is blocked, server-side AES-256 encryption is enabled, and versioning is enabled.

### Alternatives considered

- **DynamoDB only:** rejected because large payloads would be inefficient and subject to DynamoDB item-size constraints.
- **EFS or block storage:** rejected because it would unnecessarily couple the API and worker to shared filesystem infrastructure.
- **Presigned direct-to-S3 browser upload:** would reduce API bandwidth and memory usage, but adds an upload authorization flow and makes server-side pre-validation and the simple job-before-object sequence more complex.

### Trade-offs

The selected direct-upload path is easy to implement and validate, but the API and its memory/connection bandwidth are on the upload path. The supported file limit is therefore intentionally small: 9 MiB user validation against a 10 MiB multipart/request ceiling. S3 expires current objects after the configured retention period (30 days by default), removes noncurrent versions after seven days, cleans up expired delete markers, and aborts incomplete multipart uploads after seven days. A version that remains current until expiration can therefore be retained for roughly 37 days, plus S3 lifecycle processing delay; DynamoDB's 30-day TTL is asynchronous and is not an exact match for physical S3 deletion. The upload bucket also rejects requests that do not use TLS.

The non-local API profile requires `APP_S3_BUCKET` and `APP_DYNAMODB_TABLE_NAME`; local resource names are supplied only by `application-local.yml`. Missing production resource configuration therefore fails startup instead of falling back to development resources.

## 2. Use DynamoDB for job state and idempotency

### Decision

The jobs table is an on-demand DynamoDB table with composite keys `PK` and `SK`. Job items use `PK=JOB#{jobId}` and `SK=METADATA`. Idempotency mappings use `PK=IDEMPOTENCY#{sha256(key)}` and `SK=METADATA`.

The job row and its idempotency mapping are created in one DynamoDB transaction when an idempotency key is present. Duplicate requests for an active or completed job resolve the mapping and return that job without writing another S3 object. If the mapped job is `FAILED`, the API returns HTTP 409; clients must make a new attempt with a new idempotency key rather than treating the failed upload as successful.

The table enables point-in-time recovery and DynamoDB TTL on `expiresAtEpochSeconds`. No GSI is defined because there is no implemented status-query access pattern.

### Rationale

- Job status is accessed naturally by job ID.
- Atomic conditional transactions provide a safe uniqueness boundary for concurrent duplicate submissions.
- On-demand capacity avoids capacity planning for a low-volume, bursty reference workload.
- The API and Lambda can use the same durable source of truth.
- DynamoDB requires less database administration than an RDS instance and has no always-on database instance charge.

### Why two rows are used

The random job ID and caller-provided idempotency key are different identities. The full job row is optimized around `jobId`, while the small mapping row atomically reserves the idempotency hash and points to the job. A single row could use a deterministic job ID derived from the key, but that would couple public job identity to the idempotency mechanism and would complicate uploads without an idempotency key.

### Alternatives considered

- **A relational database:** offers richer queries and constraints, but adds schema migrations, connection management, and a continuously billed database tier.
- **GSI-based idempotency lookup:** rejected as the uniqueness boundary because a GSI is not a safe, strongly consistent condition for atomic job creation.
- **One row keyed by the idempotency hash:** rejected because it would not provide one simple key model for both idempotent and non-idempotent uploads.

### Trade-offs

Job rows and idempotency mappings share the configured retention period, 30 days by default. Reservation checks compare the mapping's expiry timestamp and can replace an expired mapping even while DynamoDB TTL cleanup is pending. TTL remains asynchronous for physical deletion; legacy mappings without an expiry timestamp remain reserved until backfilled or manually removed. The raw idempotency key remains on the job row until deletion and must not be treated as secret material. Point-in-time recovery adds resilience but does not replace explicit retention or backup procedures.

Existing items written before TTL was introduced do not gain an expiration attribute automatically. A migration/backfill or explicit cleanup is required if those historical items must follow the same policy.

## 3. Create the job before uploading the file

### Decision

The API persists a `PENDING` job and any idempotency mapping before the S3 write.

### Rationale

S3 event delivery can begin immediately after an object is stored. The job must already exist when the processor starts, otherwise a valid event could fail because its job record is absent.

### Trade-off

If S3 upload fails after job creation, the API performs best-effort rollback. The idempotency mapping remains reserved for that failed job during its retention period; a retry with the same key returns HTTP 409, and the client must issue a new key to create a fresh attempt. A truly ambiguous network or process failure can leave a job without an object or, conversely, an object around a failed operation. Cleanup is deliberately best-effort rather than pretending distributed transactions are available across S3 and DynamoDB.

## 4. Use S3-triggered Lambda for file processing

### Decision

A Java 25 Lambda is invoked by S3 `ObjectCreated:*` events. It reads the object, claims the job, selects a format-specific processor, and writes the final result.

### Rationale

- Processing is asynchronous and does not need a continuously running worker.
- Lambda naturally scales with bursts and is suitable for the bounded 9 MiB workload.
- Lambda is economical for a demonstration/reference workload because idle time is not billed.
- Separating processing from the API keeps HTTP latency tied to upload and persistence rather than parsing.
- CSV amounts use decimal notation only, and tied top text tokens are selected in lexical order so processor results remain compatible with the Node implementation.

### Alternatives considered

- **Process inside the API:** rejected because an upload request would wait for processing and tie worker reliability to web-task lifetime.
- **SQS-triggered ECS worker:** gives longer-running and stateful processing options, but requires continuous or separately scaled worker infrastructure for the current small workload.
- **Direct SQS between API and worker:** would require the API to publish a message and coordinate another delivery path; S3 events already identify successful durable object creation.

### Trade-offs

S3 event delivery is at least once. The processor uses a conditional DynamoDB claim and a 70-second lease to prevent duplicate concurrent processing. The Lambda timeout is 60 seconds. The initial attempt plus two asynchronous retries is deliberately bounded; the event age limit is one hour. Reserved concurrency defaults to five processor executions and two failure-handler executions to limit burst consumption of account concurrency and bound processing cost. Increase these caps only after measuring throughput; throttled asynchronous events are retried and can accumulate age.

In-memory parsing is not intended for large files. A larger-file redesign should use streaming, chunking, Step Functions, Batch, or another durable workflow.

## 5. Use a second Lambda and SQS for exhausted failures

### Decision

Exhausted asynchronous processor failures are sent to an SQS failure queue. A separate, SQS-triggered failure-handler Lambda marks eligible jobs `FAILED`. A second queue is used as the failure handler's DLQ after five receives.

### Rationale

- A failed processor invocation cannot reliably update the job to `FAILED` while the retry system is still deciding whether to attempt it again.
- The destination receives the exhausted asynchronous invocation envelope and decouples final-state handling from processor execution.
- A separate handler has a narrower IAM policy and independent timeout, memory, logs, retries, and deployment artifact.
- The final DLQ retains malformed/unrecoverable messages for investigation instead of silently discarding them.

### Trade-offs

Two queues and two Lambdas add operational surfaces, and the failure handler can only mark jobs whose processing lease/state is eligible. Queue-level alarms require operators to inspect and replay or clean up messages manually.

## 6. Separate Java handler modules and add a Lambda Layer

### Decision

The Java build contains:

- `processor-lambda`: S3 handler, format processors, S3 service, and local event server.
- `failure-handler-lambda`: SQS failure handler.
- `lambda-common`: repository behavior shared by both Lambda handlers.
- `lambda-layer`: runtime dependency archive with libraries under `java/lib`.

AWS receives two independent thin handler JARs. Both functions attach one shared Java 25 dependency Layer.

### Rationale

- Processor and failure-handler concerns deploy independently.
- A change limited to one handler no longer requires publishing the other handler's application classes.
- Shared AWS SDK, Lambda API, logging, parsing, `common`, and `lambda-common` dependencies are stored once as a versioned Layer rather than duplicated in two fat JARs.
- Thin application JARs make deployment diffs easier to inspect.
- A local shaded classifier remains available for the local event-server classpath; it is not used by AWS.

### Alternatives considered

- **One shaded fat JAR with two handlers:** valid and simpler, but both functions receive the same large artifact and are packaged together.
- **Independent shaded JARs without a Layer:** simple to run but duplicates dependencies and increases repeated upload/build output.
- **Put all application code in a Layer:** rejected because business logic would be separated from the deployed function and harder to release as an atomic handler change.

### Trade-offs

A Layer adds a fourth Maven module, a ZIP assembly, and version coordination. Lambda resolves the function JAR plus the Layer as one runtime classpath, so the application and Layer must be deployed compatibly. Layers reduce package duplication; they do not guarantee faster cold starts and are not a substitute for cold-start measurement.

## 7. Run the API and UI on ECS Fargate

### Decision

Spring Boot and Angular SSR run as separate ECS Fargate services. Tasks run in private subnets. ECS pulls images from immutable, scan-on-push ECR repositories without automatic expiration; this avoids deleting images still referenced by active or rollback task definitions, but requires manual cleanup to control storage costs.

### Rationale

- Both Spring and Angular SSR are container-friendly long-lived HTTP processes.
- Fargate removes host provisioning, patching, and cluster-node scaling from this project.
- Separate services preserve independent deployment, memory/CPU settings, and health checks.
- ECR immutable tags make a deployed image version reproducible and avoid silently replacing a tag.

### Alternatives considered

- **Run the API on EC2 or ECS EC2:** gives more infrastructure control but requires host patching/capacity management and is excessive for this reference system.
- **Put the Spring API behind Lambda/API Gateway:** multipart uploads, Spring startup, and container behavior would need redesign; the Java application is currently optimized as a conventional HTTP service.
- **Host the Angular app as static S3/CloudFront files:** is cheaper for a client-only build but is incompatible with the selected Angular SSR service.
- **One combined API/UI container:** simplifies deployment count but couples unrelated release and scaling lifecycles.

### Trade-offs

Fargate tasks are continuously billed while desired count is nonzero. The defaults are intentionally small—one task per service—but do not provide autoscaling or multi-task high availability. ECS, VPC, ALB, and API/UI services are opt-in through Terraform variables to keep a storage/processing-only deployment inexpensive.

## 8. Share one public Application Load Balancer

### Decision

A public ALB serves the browser. `/files` and `/jobs` route to Spring Boot; all other paths route to Angular SSR. The ALB health check calls the API target directly and is not a public path rule. Port 80 redirects to HTTPS, and the HTTPS listener requires an ACM certificate in the same region.

### Rationale

- One DNS name and one TLS certificate serve the browser application and API.
- Browser calls are same-origin, avoiding a second public origin and CORS requirement.
- ALB path routing is simpler than running a second ingress endpoint.
- ALB health checks reflect service health independently.

### Alternatives considered

- **Separate API and UI load balancers:** would add cost and CORS/origin management without a current requirement.
- **CloudFront:** could provide edge delivery, but adds distribution and cache behavior not needed to validate this application.

### Trade-offs

The ALB, public IPv4 use, and optional NAT gateway continue to cost money while provisioned. API Gateway is optional and proxies to an externally reachable HTTPS origin; it is not a replacement for the current ALB.

## 9. Use private ECS subnets and one NAT gateway

### Decision

Fargate services run in private subnets. The VPC has two public and two private subnets across two availability zones, but one NAT gateway in one public subnet.

### Rationale

Tasks need outbound access to AWS APIs and image/configuration dependencies but do not receive public IPs. A private-subnet topology narrows direct inbound exposure and keeps the ALB as the ingress boundary.

### Trade-offs

The design is cost-oriented, not fully AZ-resilient. A single NAT gateway is a single point of network-egress failure and is one of the main ongoing costs. A production design should use one NAT gateway per AZ or appropriate VPC endpoints where the cost/availability trade-off justifies them.

## 10. Keep API Gateway optional

### Decision

An HTTP API with HTTP proxy integration is created only when `api_origin` is set.

### Rationale

The ALB already satisfies browser ingress. API Gateway is an optional alternate entry point, created only when `api_origin` is configured. Its stage writes structured access logs to a 14-day CloudWatch log group, incurring CloudWatch ingestion/storage charges when enabled. No stage throttling is configured because the appropriate request budget depends on the client workload; establish a rate/burst limit before exposing it to untrusted traffic. Authentication and abuse controls remain production requirements.

### Trade-offs

The integration has a 30-second timeout and HTTP payload constraints. It is not configured with authentication, throttling customization, or WAF. Its presence does not bypass the ALB's need to be reachable by the gateway.

## 11. Split Terraform into independent roots

### Decision

Terraform is divided into:

1. `bootstrap`: remote-state bucket.
2. `shared`: uploads bucket and jobs table.
3. `processor`: Lambda functions, Layer, queues, event wiring, roles, logs, and alarms.
4. `api`: ECR, optional ECS/VPC/ALB, and optional API Gateway.

The application roots read shared outputs through an S3-backed Terraform remote state.

### Rationale

- Storage and state infrastructure can have a different lifecycle from application releases.
- A worker deployment does not require replanning ECS web infrastructure.
- Smaller state files reduce blast radius and make ownership clearer.
- Native S3 lock files avoid a separate DynamoDB lock table.

### Trade-offs

Apply and teardown order must be coordinated. Resource names and remote-state contracts are deployment interfaces. Existing infrastructure migrated from another state layout requires imports/state migration rather than a blind fresh apply.

## 12. Security, IAM, and observability

### Decisions

- Each Lambda has a separate IAM role and narrow service permissions.
- The ECS API task role is separate from the ECS execution role.
- ECS API/UI containers run as non-root with read-only root filesystems; each task has an ephemeral writable `/tmp` scratch volume for runtime temporary files.
- S3 public access is blocked.
- ECR tags are immutable and scan-on-push is enabled.
- CloudWatch log retention is 14 days.
- CloudWatch alarms cover Lambda errors, duration, throttles, visible queue messages, failure-queue age, ALB/API/UI 5xx responses, target health, and ECS API/UI CPU and memory.
- The ALB writes access logs to an encrypted private S3 bucket retained for 30 days.
- The uploads bucket permits TLS-only access.
- SNS notifications are optional and use an existing topic rather than provisioning one.
- Incoming `X-Correlation-Id` values are trimmed and accepted only when they contain 1–128 ASCII letters, digits, periods, underscores, or hyphens; other values are replaced with a generated UUID before being echoed or logged. This bounds and sanitizes a client-controlled diagnostic field, at the cost of not preserving arbitrary upstream trace identifiers.
- Production application logging is INFO and AWS SDK logging is WARN; local profile logging is DEBUG.
- Swagger and OpenAPI are disabled by default and enabled only in the local profile. The public ALB also returns 404 for documentation routes as defense in depth, including API-only deployments.
- API and UI responses include baseline security headers; CSP is limited to `frame-ancestors 'none'` to avoid breaking Angular SSR scripts. HSTS is sent by the HTTPS-facing production path.
- Java application log messages use job IDs rather than upload filenames or S3 object keys.

### Known gaps

The reference deployment has no end-user authentication/authorization, WAF, request throttling policy, autoscaling configuration, or dashboards. It must not be exposed as a public production upload service without these controls. ECS task security groups retain broad outbound access through the NAT gateway to keep the test topology simple; production egress restriction would require VPC endpoints or another controlled egress layer, with additional cost and configuration. GitHub Actions runs build/test, Dependency-Check with a CVSS 7.0 failure threshold, Terraform validation, and Trivy image scans. Configure the optional `NVD_API_KEY` Actions secret to reduce NVD feed update latency and rate limiting; without it the dependency scan still runs but may be slow. Fixable HIGH/CRITICAL image findings fail CI; a second non-blocking scan logs all HIGH/CRITICAL findings, including unfixed ones, for review. Dependabot also tracks GitHub Actions. Infrastructure deployment promotion and rollback remain operator-run.

The Java API's catch-all exception handler currently returns a generic 500 without logging the exception. This avoids returning internal details, but unhandled API failures may lack useful server-side diagnostics; add correlation-ID-linked error logging before production use. Both backends also persist exception messages as job `errorMessage` values and return them through job-status lookups. That is useful for the reference UI, but may expose provider or implementation details; a public deployment should return client-safe error codes/messages and keep detailed causes in correlated server-side logs.

## 13. Cost controls

### Decisions

- API/ECS infrastructure is disabled by default.
- Shared storage and Lambda use serverless/pay-per-use services.
- One Fargate task is used per enabled service.
- One NAT gateway is used for the entire environment.
- Log retention is capped at 14 days.
- ECR uses immutable tags and scan-on-push without automatic image expiration. Keeping tagged images avoids expiring an image still referenced by an active or rollback ECS task definition; operators must prune only after the rollback window, so ECR storage can grow.
- CloudWatch alarms do not require SNS; API and processor roots accept an existing same-region topic for notifications.
- Processor and failure-handler Lambdas have reserved concurrency defaults of five and two.
- The jobs table has DynamoDB deletion protection enabled by default; disable it only for an intentional disposable-stack teardown.
- ALB logs expire after 30 days.
- The ALB log bucket is not force-emptied by default during Terraform destroy; an explicit opt-in is required to delete retained logs early.
- The optional account-wide monthly AWS Budget is disabled by default; enable it once per account with an owner-selected threshold and notification address.
- The Node API and Angular/Java images run as non-root users.

### Trade-offs

The account-wide budget sends actual-spend notifications at 80% and 100% and a forecast notification at 100%. It does not stop or cap AWS charges, and its notification email is stored in bootstrap Terraform state.

ECR repositories and the uploads bucket also require explicit destructive opt-ins during teardown. `ecr_force_delete` removes all images, and `uploads_force_destroy` removes current and noncurrent object versions; both default to `false` to protect deployment and user data. The opt-in makes disposable-stack cleanup easier but permanently deletes retained artifacts/data.

ALB, Fargate, NAT, and public IPv4 charges continue while provisioned, even at low request volume. Enabling the API/UI is therefore an explicit deployment decision, and test environments should be destroyed when not needed.

## Known constraints and future improvements

### Authentication and authorization

Authentication is intentionally not implemented in this reference release. The public ALB currently protects neither upload nor job-result access; a caller with a job ID can request that job. CORS is not a substitute for identity or authorization.

Before public production use:

1. authenticate users with Cognito, OIDC, or the organization's identity provider;
2. associate each job with a stable user/tenant subject;
3. authorize `GET /jobs/{jobId}` against that owner rather than relying on UUID secrecy;
4. add upload quotas, per-principal rate limits, and WAF/bot controls;
5. define administrative/DLQ access separately from end-user access.

### Presigned S3 uploads for 300 MB to 1 GB

The current 9 MiB direct multipart path should not be enlarged to 300 MB or 1 GB. API Gateway, ALB, Spring multipart buffering, Fargate memory, Lambda memory, and in-memory parsers would all become unsuitable constraints.

A future large-file design should:

1. authenticate and authorize the caller;
2. create a `PENDING` upload session/job;
3. return a short-lived, content-length/content-type-constrained presigned S3 URL or multipart-upload part URLs;
4. have the browser upload directly to S3 rather than through Spring/Fargate/API Gateway;
5. require the client to confirm completion, and use the final S3 event as the authoritative processing trigger;
6. validate object metadata, expected size/checksum, MIME type, and ownership before processing;
7. use streaming or multipart/chunk processing in an ECS/Batch/Step Functions worker instead of loading the whole file in Lambda memory;
8. define checksum/deduplication, retention, cancellation, malware scanning, and abandoned-multipart cleanup.

This design reduces API bandwidth and memory usage but introduces presigned URL creation, upload-session state, resumability, and stronger object-validation requirements.

## Frequently asked questions

### Why use an Angular SSR server instead of pure SSG?

The Angular project is **SSR-capable**, but its route policy currently sets all routes to `RenderMode.Prerender`. The initial page output is therefore generated at build time, similar to SSG. A Node/Express server is still retained because it must:

- serve the browser bundle and prerendered output,
- expose `/healthz` for ECS/ALB health checks, and
- generate `/runtime-config.json` from the `API_URL` environment variable without rebuilding the image.

Pure static hosting with S3/CloudFront would be reasonable if the runtime-config requirement were replaced by build-time configuration or a separate configuration endpoint. The current container model allows one immutable UI image to be promoted between environments.

### Why is there Node.js in the Java architecture at all?

Node.js is used only to run the Angular SSR/prerender server. The business API and file processor remain Java/Spring Boot. Angular's build and server tooling is JavaScript-based even when the backend is Java.

### Why must `NG_ALLOWED_HOSTS` be configured for production?

Angular's server validates incoming host headers before rendering/serving a route. Build-time allowlisting is limited to local development hosts, so Terraform passes `ui_allowed_hosts` to the UI container as `NG_ALLOWED_HOSTS`. The task definition has a precondition requiring the hostname from `ui_origin` to be included. This prevents a production ALB or custom domain from being rejected as an unapproved host; wildcard `*` is not used.

### Why host the Angular UI on ECS Fargate instead of S3 and CloudFront?

ECS Fargate preserves the existing SSR-capable Express server and supports runtime configuration and server health endpoints. S3 and CloudFront would generally be cheaper and simpler for static output, and should be reconsidered if runtime server features are removed. It is not chosen because the UI needs SSR-generated business data; the application is currently primarily browser-interactive.

### Do we need both Spring Boot and Lambda?

Yes, in the selected design they solve different workloads:

- Spring Boot handles synchronous HTTP uploads, validation, and job queries.
- Lambda handles an asynchronous S3 event and scales with file-processing demand.

Could both responsibilities run in one ECS service or in API Gateway/Lambda? Yes, but that would exchange the current separation and operational model for longer-lived worker coordination or Lambda multipart/framework trade-offs.

### Why are there two Lambda functions instead of one?

The processor handles untrusted files and normal S3 events; the failure handler handles exhausted failure envelopes from SQS and only updates eligible job state. Separate functions provide independent artifacts, IAM policies, memory, timeouts, logs, alarms, and retry behavior. One function with multiple entrypoints is technically possible but couples those failure modes and deployment concerns.

### Why does Java use a Lambda Layer?

The Java package contains a substantial dependency graph, especially the AWS SDK, DynamoDB Enhanced Client, Jackson, CSV, and logging libraries. With thin function JARs, a Layer avoids repeating that common classpath in both function artifacts.

The Layer is an optimization for deployment/package structure, not proof of lower cold-start latency. Its compatibility must be verified whenever application or dependency versions change.

### Why not put the Java handler code itself in the Layer?

A Layer is intended here for relatively stable runtime libraries. Putting application handlers in the Layer would make a small business-code change look like a dependency/Lambda Layer release and would split one handler deployment across multiple artifacts. Keeping application classes in each thin JAR makes rollback and source attribution clearer.

### Why is the same shared Layer attached to both functions if they use different dependencies?

Sharing one Layer keeps dependency versioning simple and avoids multiple Layer release tracks for two small functions. It carries some libraries that may only be needed by one function, such as S3. If artifact-size or cold-start measurements justify further optimization, the Layer can be split by dependency boundary; that is not currently necessary.

### Why use S3 events instead of sending an SQS message directly from the API?

The S3 write is the durable signal that a file exists and is ready to process. Direct queue publication would add another operation and failure pair to the upload sequence. S3 events make the trigger implicit in successful object creation.

SQS remains part of the failure path because processor asynchronous retry exhaustion needs a durable, inspectable destination.

### Why can the same S3 event produce only one successful job update?

The processor uses a conditional DynamoDB transition and processing lease. S3/Lambda delivery may be at least once, but the job state machine prevents an active or terminal job from being processed as a second active execution. The failure handler applies similar state/lease conditions when deciding whether it may mark a job `FAILED`.

### Why does the system keep two DynamoDB rows?

One row is the job source of truth. The second is a small, atomically reserved mapping from the hashed idempotency key to the generated job ID. They provide different lookup identities. A deterministic job ID could eliminate the mapping, but would alter job IDs and complicate non-idempotent uploads.

### Why is TTL configured on jobs and idempotency rows?

The default DynamoDB retention window is 30 days. Both rows receive `expiresAtEpochSeconds`, and the current S3 object version expires after the same configured period. S3 noncurrent versions are retained for seven days after becoming noncurrent, so a version that remains current until expiration can persist for roughly 37 days, plus lifecycle processing delay. Expired delete markers are cleaned up. DynamoDB TTL is asynchronous, so the application does not depend on deletion happening at the exact second. DynamoDB deletion protection is separate from PITR and must be explicitly disabled before intentionally destroying the shared stack.

### Why keep raw idempotency keys on the job record?

It preserves traceability and current implementation compatibility. The key should not be sensitive or secret because the row can be read by authorized operators and logs may mention upload context. A future hardening change could remove the raw value and retain only its digest, provided downstream behavior does not depend on it.

### Why use DynamoDB instead of RDS?

The application needs key-based job lookup and atomic uniqueness for idempotency, not relational joins or complex reporting. DynamoDB offers on-demand operation with no database server to run. RDS becomes attractive if strong relational constraints, reporting, transactions across multiple application entities, or existing operational expertise outweigh its provisioned-capacity and administration costs.

### Why is no DynamoDB status GSI defined?

There is no application access pattern that lists all jobs by status. A GSI whose partition key is only one of four status values is also at greater risk of uneven partition activity. If a status query becomes necessary, the key design must include a suitable time/tenant bucket and the query must be implemented and tested rather than provisioning a speculative index.

### Why use ECS Fargate instead of EC2?

The application needs conventional long-lived containers but not host-level control. Fargate removes host provisioning and patching and is simple for a reference deployment. EC2 or an autoscaling container platform can be cheaper at steady high utilization or when custom networking/runtime control is required.

### Why does the API run continuously instead of on Lambda?

Spring Boot is already packaged and operated as an HTTP service, including multipart upload validation and framework middleware. Lambda could host an HTTP adapter, but Java cold starts, upload payload/proxy limits, and the Spring service lifecycle would need additional design and measurement.

### Why use one ALB instead of API Gateway directly?

The ALB serves both the UI and API on one origin and provides path routing and service health checks. API Gateway adds proxy and policy capabilities but would duplicate the current ingress path unless those capabilities are actually required.

### Why is API Gateway present but optional?

It is an alternate proxy entry point for clients or a future gateway policy layer. It is disabled when `api_origin` is empty so the default deployment does not create and maintain an unused ingress route. Enabling it does not add authentication or remove the ALB.

### Why is the ECS network in private subnets?

Private tasks are not directly addressable from the internet; the ALB is the public workload ingress. A NAT gateway provides outbound access for external/AWS endpoints. VPC endpoints may be added for high-volume or highly restricted egress scenarios.

### Why is there only one NAT gateway?

It is the lowest-cost conventional private-subnet egress design for this small environment. The trade-off is a single-AZ network dependency. A production availability requirement would justify one NAT gateway per AZ or selected VPC endpoints.

### Why are ECS services disabled by default?

S3, DynamoDB, and Lambda can be tested at low request volume with relatively little idle cost. Fargate, ALB, NAT, and public IPv4 resources accrue ongoing cost even without requests. Opt-in deployment lets storage/worker testing happen separately and reduces accidental idle spend.

### Why combine S3 versioning with lifecycle rules?

Versioning protects against accidental overwrite/deletion. Current objects expire after the configured retention period, noncurrent versions after seven days, expired delete markers are cleaned up, and incomplete multipart uploads are aborted after seven days. A version that remains current until expiration can therefore be retained for roughly the configured period plus seven days, and lifecycle execution is asynchronous. This bounds recovery storage instead of allowing versioned data to grow indefinitely.

### Why is point-in-time recovery enabled for DynamoDB?

It provides a recovery window for accidental data changes without adding a scheduled backup workflow. It is not a substitute for application-level export, cross-region recovery, or an audited retention/deletion policy.

### Why are only 14 days of logs retained?

Fourteen days balances short-term debugging and testing cost. It is not appropriate for every compliance or audit requirement. Longer retention or archival to S3 should be driven by an explicit operational requirement.

### Why are alarms configured but SNS notifications optional?

Alarms can be visible in CloudWatch without requiring a topic. Supplying an existing SNS topic keeps notification delivery and incident ownership outside this project and avoids assuming one global paging/email destination.

### Why are there no authentication, WAF, rate limiting, or autoscaling rules?

Those controls depend on the intended audience, threat model, abuse budget, and traffic profile. The repository is a reference implementation, not a complete public service. They must be designed before internet-facing production use rather than filled with arbitrary defaults.

### What does CI/CD validate today?

GitHub Actions runs tests/builds, OWASP Dependency-Check with a CVSS 7.0 failure threshold, Terraform formatting and validation for all four roots, and Trivy image scans. The optional `NVD_API_KEY` Actions secret reduces dependency-check feed update latency and rate limiting; the scan still runs without it, but may be slow. Fixable HIGH/CRITICAL image findings fail CI; a second non-blocking scan logs all HIGH/CRITICAL findings, including unfixed ones, for review. Workflow actions and Docker base images are pinned to immutable commit/image digests; Dependabot monitors Maven, Docker, GitHub Actions, and each Terraform root for updates. Terraform is not yet scanned with an IaC security policy tool: add that after establishing reviewed findings and exceptions for intentional public ingress and egress. A production deployment pipeline should additionally add AWS credentials with least privilege, environment approvals, Terraform plan review, artifact provenance, immutable release promotion, smoke tests, and automated rollback.

## Revisit triggers

Re-evaluate these decisions if:

- File size or duration exceeds Lambda's current bounded processing model.
- The system requires authentication, tenant isolation, malware scanning, or stronger upload controls.
- A different legal/compliance retention period replaces the default 30-day policy.
- Authentication, authorization, quotas, and abuse controls are required for public use.
- Uploads move above the direct-upload limit and require presigned S3 multipart upload.
- Idempotency keys must expire after a defined window.
- Traffic requires autoscaling, multi-AZ egress resilience, or multi-task minimum capacity.
- Deployment frequency or Layer compatibility becomes difficult; consider automating artifact build/versioning in CI/CD.
- Java Lambda cold-start measurements show the Layer/package split is not improving the desired operational outcome.

