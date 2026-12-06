# Centralized KYC System — Complete Interview Preparation Guide

> This document covers every angle an interviewer can probe: project overview, architecture decisions, security, Kafka event design, database choices, API design, Kubernetes, and Java/Spring Boot internals — with concrete answers grounded in the actual codebase.

---

## Table of Contents

1. [Project Overview Questions](#1-project-overview-questions)
2. [System Design & Architecture](#2-system-design--architecture)
3. [Microservices Design](#3-microservices-design)
4. [Apache Kafka & Event-Driven Architecture](#4-apache-kafka--event-driven-architecture)
5. [Security Architecture](#5-security-architecture)
6. [Database Design & Choices](#6-database-design--choices)
7. [API Gateway & Routing](#7-api-gateway--routing)
8. [Redis Usage](#8-redis-usage)
9. [KYC Domain & Business Logic](#9-kyc-domain--business-logic)
10. [Consent Management Flow](#10-consent-management-flow)
11. [OTP & Authentication Flow](#11-otp--authentication-flow)
12. [Notification System](#12-notification-system)
13. [AI Service Integration](#13-ai-service-integration)
14. [Spring Boot & Java Internals](#14-spring-boot--java-internals)
15. [Docker & Kubernetes](#15-docker--kubernetes)
16. [Testing & Code Quality](#16-testing--code-quality)
17. [Fault Tolerance & Resilience](#17-fault-tolerance--resilience)
18. [Observability & Logging](#18-observability--logging)
19. [Behavioral / HR Questions Tied to the Project](#19-behavioral--hr-questions-tied-to-the-project)
20. [Tricky / Deep-Dive Questions](#20-tricky--deep-dive-questions)

---

## 1. Project Overview Questions

### Q1: Explain the Centralized KYC project in one paragraph.
**A:** The platform is a distributed, event-driven identity verification system that lets any authorized bank reuse a single, cryptographically verified KYC profile instead of re-collecting documents from the customer every time. A user registers once, verifies identity through DigiLocker (Aadhaar/PAN fetch simulation), and receives a KYC status of ACTIVE. When a bank needs KYC, the platform sends the user an OTP-secured consent request. After the user approves it, the platform shares only the specific documents the bank requested — Aadhaar, PAN, or Address Proof — and the bank receives that data asynchronously via Kafka. The whole thing runs as 11 Spring Boot microservices behind a reactive API Gateway, with Kafka for event streaming, Redis for OTPs and token blacklisting, MySQL for transactional data, and MongoDB for bank-side KYC document storage.

---

### Q2: What problem does "centralized KYC" solve in the real world?
**A:** Currently every bank in India runs its own KYC collection process. A customer opening accounts at three banks fills out the same form and submits the same documents three times. Central KYC removes this duplication by acting as a single trusted repository. Banks send a consent-gated request and receive verified data instead of raw documents. The system aligns with the RBI's C-KYC (Central KYC Registry) concept — a central store that reduces compliance cost, fraud risk, and customer friction.

---

### Q3: Who are the actors in the system and what does each do?
**A:**
- **Customer/User** — Registers, completes DigiLocker-based KYC once, then approves or rejects bank consent requests.
- **Bank** — Registers on the platform, initiates KYC requests for their customers, receives approved KYC data.
- **Admin** — Can bypass KYC for low-risk users (not HIGH_RISK), manage risk levels, and view audit logs.
- **DigiLocker (simulated)** — Fetches verified Aadhaar, PAN, name, DOB, and address data for the user.

---

### Q4: What technologies did you use and why?
**A:**
| Technology | Reason |
|---|---|
| Spring Boot 3.4.2 | Production-grade, reactive-ready, strong ecosystem for microservices |
| Spring Cloud Gateway | Reactive non-blocking edge router with built-in filter chain |
| Netflix Eureka | Service discovery without hardcoded service URLs |
| Apache Kafka | Durable, ordered, replayable async event bus between services |
| Redis | Sub-millisecond OTP storage with TTL, JWT blacklist, session registry |
| MySQL | ACID-compliant transactional data (users, consents, logs) |
| MongoDB | Schema-flexible KYC documents (varying fields per document type) |
| Java 21 LTS | Virtual threads (future-ready), modern language features, long-term support |
| Docker + Docker Compose | Local environment reproducibility |
| Kubernetes + Kustomize | Production orchestration with HPA, PDB, NetworkPolicy |
| Flyway | Version-controlled, auditable database schema migrations |

---

## 2. System Design & Architecture

### Q5: Draw the high-level architecture and walk me through it.
**A:** The request flow has four zones:

```
Customer / Bank → TLS Ingress → API Gateway (8083)
                                    ↓ JWT validation
                                    ↓ Redis blacklist check
                                    ↓ Rate limiting (VisitorId key)
                                    ↓ Route via Eureka (lb://)
              ┌──────────────────────────────────────────┐
              │            Microservices Tier             │
              │  UserService | BankService | Consent     │
              │  KycMgmt     | DigiLocker  | Notification │
              │  Email       | AI          | LogMonitor   │
              └──────────────────────────────────────────┘
                                    ↕ Kafka Events
                             MySQL │ MongoDB │ Redis
```

The Gateway is the only entry point from the internet. Services discover each other via Eureka and communicate synchronously (Feign) or asynchronously (Kafka). Logs from every service flow to `log-info`, `log-warning`, and `log-error` Kafka topics, consumed by LogMonitoringSystem which persists them to MySQL.

---

### Q6: Why did you choose an event-driven architecture instead of REST for inter-service communication?
**A:** Three key reasons:
1. **Decoupling** — The ConsentService doesn't need to know BankService exists. It publishes `consent-response-topic`; whoever cares consumes it.
2. **Resilience** — If BankService is down when a user approves consent, the Kafka message waits. When BankService recovers, it processes the event. No data is lost.
3. **Auditability** — Kafka retains a durable, ordered log of every event. That is valuable for a regulated financial domain where audit trails are mandatory.

Feign is used only where a synchronous answer is required at the same moment (e.g., KycOrchestrationService calling UserFeignClient to get the user's global ID before publishing a consent event).

---

### Q7: What is the KycCommons module and why does it exist?
**A:** `KycCommons` is a shared Maven library (`org.rbi.kyc:KycCommons`) that all microservices depend on. It contains:
- Shared event classes (`ConsentRequestEvent`, `KycDataEvent`, `DigiLockerDataFetchedEvent`, `NotificationEvent`, etc.)
- Shared DTOs (`UserDto`, `ApiErrorResponse`)
- Shared enums (`ConsentStatus`, `DocumentType`, `KycStatus`, `LogLevel`)
- Shared security utilities (`EncryptionUtil` with AES-256-GCM, `StringCryptoConverter`)
- Kafka topic name constants (`KafkaConstants`)

Without it, each service would redefine the same event classes, leading to serialization mismatches across the Kafka bus. It acts as the shared schema contract between producers and consumers.

---

### Q8: How does service discovery work in this system?
**A:** The `DiscoveryService` runs Netflix Eureka Server on port 8761. Every other microservice is a Eureka client — on startup, it registers with its service name (e.g., `BANKSERVICE`, `CONSENT-SERVICE`). The API Gateway routes use `lb://BANKSERVICE` URIs, so Spring Cloud LoadBalancer resolves the actual host/port at runtime. This means services can scale horizontally without changing any configuration.

---

### Q9: How does the complete KYC onboarding flow work end to end?
**A:**
1. **User registers** on UserService → status set to `KYC_PENDING`.
2. **OTP sent** via Kafka to EmailService (topic: `userservice-otp-topic`).
3. **User verifies OTP** → logs in, receives JWT.
4. **DigiLocker flow**: User hits DigiLockerService → OTP sent to email (topic: `digilocker-otp-topic`) → after OTP verification, `processVerification()` publishes `DigiLockerDataFetchedEvent` to `digilocker-data-fetched` topic.
5. **KycManagementService** consumes `digilocker-data-fetched`, saves `KycRecord` and `KycEntity` with status `VERIFIED`, publishes `KycVerificationSuccessEvent` to `kyc-verification-success`.
6. **UserService** consumes `kyc-verification-success`, updates user status to `ACTIVE`.
7. **User is now KYC-verified** and can be targeted by banks.

---

### Q10: What is the bank KYC request flow?
**A:**
1. Bank calls `POST /bank/kyc/initiate` with customer email and requested documents.
2. `KycOrchestrationService` calls `UserFeignClient` to resolve the global `userId` from email.
3. It checks user status is `ACTIVE` (KYC verified). If not, throws `KycNotVerifiedException`.
4. Creates a `Consent` record with status `CONSENT_PENDING` in its own MySQL DB.
5. Publishes `ConsentRequestEvent` to `consent-request-topic`.
6. `ConsentService` consumes the event, creates its own `ConsentRecord`, then publishes a `NotificationEvent` to push a WebSocket notification to the user.
7. User receives the consent notification on the frontend.
8. User requests an OTP for the consent action → 6-digit OTP stored in Redis with 3-minute TTL.
9. User submits consent action (ACCEPT/REJECT) + OTP.
10. If ACCEPT: `ConsentService` updates record to `APPROVED`, publishes `ConsentResponseEvent` to `consent-response-topic`.
11. `KycManagementService` consumes `ConsentResponseEvent`, filters KYC data to only the requested documents, publishes `KycDataEvent` to `kyc-data-topic`.
12. `BankService` consumes `KycDataEvent`, updates consent status to `ACTIVE`, saves KYC data to MongoDB.

---

## 3. Microservices Design

### Q11: How did you handle shared code without creating tight coupling?
**A:** The `KycCommons` shared library approach. It is a pure data/contract library with no Spring beans that could create startup dependencies. It only contains POJOs (events, DTOs, enums), one utility class (`EncryptionUtil`), and constants. Services that consume Kafka events import the event class from commons, so serialization is guaranteed to be consistent.

---

### Q12: How do services communicate synchronously? Why Feign?
**A:** OpenFeign (Spring Cloud OpenFeign) is used for synchronous inter-service calls. For example:
- `BankService` → `UserFeignClient` → `UserService` (to resolve userId from email)
- `ConsentService` → `UserFeignClient` → to get user email for OTP
- `ConsentService` → `BankFeignClient` → to get bank name for notification

Feign was chosen because it generates a type-safe HTTP client from a Java interface, integrates with Eureka for load balancing (`lb://USERSERVICE`), and reduces boilerplate compared to `RestTemplate`. The tradeoff is synchronous blocking — which is why the critical async paths use Kafka.

---

### Q13: How do you prevent duplicate KYC initiation for the same customer and bank?
**A:** In `KycOrchestrationService.initiateKyc()`, after finding or creating the `BankCustomer` record, the code checks if the customer already has consent IDs. It fetches the latest consent and throws `AlreadyVerifiedException` if its status is `ACTIVE` or `ACTIVE_OVERRIDE`. This prevents a bank from triggering multiple overlapping KYC flows for the same user.

---

### Q14: What is the KYC bypass and when is it used?
**A:** Admins can call `POST /bank/kyc/bypass` to manually mark a customer as `ACTIVE_OVERRIDE` without a full consent flow. This is intended for exceptional compliance situations. Two guardrails:
1. Users with `riskLevel = HIGH_RISK` cannot be bypassed — the system throws a `RuntimeException` with a clear message.
2. The endpoint itself requires the `ADMIN` role, enforced at the API Gateway via path-based RBAC in `JwtFilter.java` (`/bank/kyc/bypass` requires `ADMIN`).
The override reason is stored on the `BankCustomer` record for audit purposes.

---

### Q15: How is the user's global ID handled vs. email?
**A:** A deliberate design decision: banks and services never store or use a user's email as the primary identifier. They store the `userId` — a UUID generated by UserService on registration. When BankService receives a request with an email, it calls `UserFeignClient.getUserDetails(email)` to resolve the immutable `userId` first. This decouples identity from contact details, which can change. The code comment in `KycOrchestrationService` explicitly says: *"Resolve immutable Global User ID instead of volatile email"*.

---

## 4. Apache Kafka & Event-Driven Architecture

### Q16: List all Kafka topics and their purpose.
**A:**

| Topic | Producer | Consumer(s) | Purpose |
|---|---|---|---|
| `userservice-otp-topic` | UserService | EmailService | Email OTP for user login |
| `bankservice-otp-topic` | BankService | EmailService | Email OTP for bank login |
| `digilocker-otp-topic` | DigilockerService | EmailService | Email OTP for DigiLocker verification |
| `consent-otp-topic` | ConsentService | EmailService | Email OTP for consent action |
| `consent-request-topic` | BankService | ConsentService | Trigger consent flow for user |
| `consent-response-topic` | ConsentService | BankService, KycManagementService | Notify consent approval/rejection |
| `kyc-data-topic` | KycManagementService | BankService | Deliver filtered KYC data to bank |
| `digilocker-data-fetched` | DigilockerService | KycManagementService | Deliver verified DigiLocker data |
| `kyc-verification-success` | KycManagementService | UserService | Update user status to ACTIVE |
| `notifications` | Multiple services | NotificationSystem | Real-time WebSocket push routing |
| `notification-events-topic` | ConsentService, BankService | NotificationSystem | Notification trigger events |
| `log-info` | All services | LogMonitoringSystem | Audit logging |
| `log-warning` | All services | LogMonitoringSystem | Warning events |
| `log-error` | All services | LogMonitoringSystem | Error events |

---

### Q17: Why use Kafka for OTP delivery instead of calling EmailService directly?
**A:** Direct synchronous calls would couple the OTP-generating service to EmailService. If EmailService is slow or down:
- With REST: the OTP request to UserService would hang or fail, degrading user experience.
- With Kafka: UserService generates and stores the OTP in Redis immediately, publishes the event to Kafka, and returns a success response. EmailService delivers the email asynchronously. The user experience is never blocked by email delivery latency.

Additionally, all email sending goes through one standardized Kafka event (`CreateOtpEvent`) regardless of which service triggered it, so EmailService has a single consistent contract.

---

### Q18: What Kafka consumer group strategy is used and why?
**A:** Each microservice has its own group ID:
- `bank-service-group` — BankService
- `consent-service-group` — ConsentService
- `kyc-management-group` — KycManagementService
- `notification-group` — NotificationSystem

This means every service receives every message from a topic independently. For example, both BankService and KycManagementService consume `consent-response-topic` with different group IDs. If they shared a group ID, Kafka would deliver each message to only one of them, breaking the fan-out requirement.

The LogMonitoringSystem uses a batch listener (`kafkaListenerContainerFactory`) to consume log events in bulk for efficiency.

---

### Q19: The NotificationKafkaConsumer uses `@RetryableTopic`. Explain how it works.
**A:** `@RetryableTopic(attempts = "3", backoff = @Backoff(delay = 1000, multiplier = 2.0))` means:
- If the consumer throws an exception, Kafka retries the message up to 3 times.
- The delay between retries uses exponential backoff: 1s, then 2s.
- If all 3 attempts fail, the message goes to a Dead Letter Topic (DLT) based on `DltStrategy.FAIL_ON_ERROR`.
- `autoCreateTopics = "false"` means retry and DLT topics must exist beforehand, preventing accidental topic creation in production.

This prevents a single bad notification event from blocking the entire consumer partition while still guaranteeing eventual processing or explicit failure capture.

---

### Q20: How does the KYC data flow from KycManagementService to BankService? Why not a direct API call?
**A:** Flow: `ConsentService` → (Kafka `consent-response-topic`) → `KycManagementService` → (Kafka `kyc-data-topic`) → `BankService`.

It's not a direct API call because:
1. **Bank isn't the caller** at this point — the user just approved consent. There's no pending HTTP request to respond to.
2. **Consistency** — KycManagementService publishes `KycDataEvent` only after verifying the consent is `APPROVED` and filtering data to exactly what the bank requested (AADHAAR, PAN, ADDRESS_PROOF). A direct call could race with the consent update.
3. **Auditability** — the Kafka event is a durable record that KYC data was sent for a specific `consentId`, `userId`, and `bankId`.

---

### Q21: How does document-level filtering work before KYC data is sent to a bank?
**A:** In `ConsentResponseConsumer.consumeConsentResponse()`, when status is `APPROVED`, the code checks `event.getRequestedDocuments()` — a `List<DocumentType>`. It then conditionally adds only matching fields:
```java
if (event.getRequestedDocuments().contains(DocumentType.AADHAAR))
    kycData.put("aadhaarNo", record.getAadharNumber());
if (event.getRequestedDocuments().contains(DocumentType.PAN))
    kycData.put("pan", record.getPanNumber());
```
Banks that only need PAN for tax verification never receive Aadhaar data. This implements data minimization — a core GDPR and DPDP Act principle.

---

## 5. Security Architecture

### Q22: What is your security model at the API Gateway?
**A:** The gateway implements a layered security approach:

1. **Public path whitelist** — Specific paths like `/user/register`, `/user/otp/*`, `/bank/kyc/register` bypass JWT validation entirely. All others require a valid Bearer token.
2. **JWT signature verification** — The `JwtService` validates the HMAC-SHA256 signature using the same `${JWT_SECRET}` shared across services.
3. **Token expiry check** — Expired tokens are rejected with a 401 and RFC 7807-compliant JSON error body.
4. **Redis blacklist check** — The token's `jti` (JWT ID) claim is checked against Redis key `blacklist:{jti}`. Revoked tokens (from logout) are rejected even if cryptographically valid.
5. **Path-based RBAC** — `/user/**` requires `USER` or `ADMIN` role; `/bank/kyc/bypass` requires `ADMIN`. Violations return 403 Forbidden.
6. **Context header injection** — After validation, `X-User-Id`, `X-User-Role`, `X-Bank-Id`, and `X-Correlation-Id` are added to the mutated downstream request.

---

### Q23: Why check the Redis blacklist AND validate the JWT signature? Isn't one enough?
**A:** They cover different attack surfaces:
- **JWT validation** catches forged or tampered tokens, expired tokens, and tokens from an unknown issuer. This works without network I/O.
- **Redis blacklist** catches legitimately signed, non-expired tokens that belong to a user who has logged out. Without the blacklist, a stolen token from a logged-out session would still grant access until its natural expiry (1 hour by default).

The gateway also handles Redis failure gracefully — if the Redis check throws an exception, it logs a warning and falls back to cryptographic-only validation, preventing a Redis outage from locking out all users.

---

### Q24: How is logout implemented?
**A:** `POST /user/logout` (UserService) and the equivalent in BankService both:
1. Extract the `jti` claim from the JWT using `jwtService.extractJti(token)`.
2. Calculate remaining TTL: `expiration.getTime() - System.currentTimeMillis()`.
3. Store `"blacklist:{jti}" → "true"` in Redis with that TTL.

The key expires automatically when the token would have expired anyway, so Redis doesn't accumulate dead keys indefinitely. The gateway's blacklist check then catches any further use of that token.

---

### Q25: How is PII data protected at rest?
**A:** `EncryptionUtil` in KycCommons implements AES-256-GCM encryption:
- A random 12-byte IV is generated for every encryption operation.
- The IV is prepended to the ciphertext, then Base64-encoded.
- The 256-bit key is loaded from `${encryption.secret-key}` (injected from environment / Kubernetes Secret) on startup via `@PostConstruct`.
- `StringCryptoConverter` is a JPA `AttributeConverter` that transparently encrypts on `convertToDatabaseColumn()` and decrypts on `convertToEntityAttribute()`.

Fields annotated with this converter — Aadhaar number, PAN, phone number, first name, last name — are stored encrypted in MySQL. The application never persists these fields in plaintext. GCM provides both confidentiality (AES) and integrity (authentication tag), so tampered ciphertext is detected.

---

### Q26: Why use AES-GCM instead of AES-CBC?
**A:** AES-CBC provides confidentiality but not integrity. An attacker who can flip bits in a CBC ciphertext can produce a different plaintext without detection. AES-GCM includes a 128-bit authentication tag, so any modification of the ciphertext — even a single byte — causes decryption to fail with an exception. For PII data like Aadhaar numbers in a financial system, this authenticated encryption is mandatory.

---

### Q27: How did you prevent privilege escalation in login?
**A:** An earlier version accepted the role from the client's OTP verification request. The fix in `UserServiceImpl.getLoginResponseDto()`:
```java
String userRole = user.getRoles() != null ? user.getRoles().name() : "USER";
String token = jwtService.generateToken(user.getEmail(), userRole);
```
The role is read from the `UserEntity` persisted in MySQL, not from the incoming `OtpVerificationDto`. A client sending `role: ADMIN` in the request body cannot escalate their privileges.

---

### Q28: What is the OTP lockout mechanism and how does it work across services?
**A:** Every service that handles OTP verification (UserService, BankService, ConsentService, DigilockerService) follows the same Redis-backed pattern:
1. **TTL**: OTP is stored in Redis with a 3-minute TTL. After 3 minutes, `get()` returns `null`, which triggers an `InValidOtpException("Expired or invalid OTP")`.
2. **Attempt counter**: Each failed verification increments `otp_attempts:{key}` in Redis.
3. **Lockout**: When attempts reach 3, the OTP and attempt counter are deleted, and `otp_locked:{key} = "locked"` is set with a 15-minute TTL.
4. **Lock check**: Every `generateAndSendOtp()` and `verifyOtp()` call first checks `hasKey("otp_locked:{key}")` and rejects immediately if locked.
5. **Reset**: Successful verification deletes both the OTP and attempt counter.

---

### Q29: How do downstream services verify JWT claims? Don't they just trust the gateway headers?
**A:** No — that would be a naive trust model. Each downstream service independently re-validates JWTs using `JwtAuthenticationFilter`, which is a `OncePerRequestFilter` that re-parses the `Authorization` header. The same `${jwt.secret}` is configured on every service. This means even internal requests (bypassing the gateway) cannot inject fake `X-User-Id` headers to impersonate another user. The gateway is defense-in-depth, not the only line of defense.

---

## 6. Database Design & Choices

### Q30: Why use both MySQL and MongoDB? When did each make sense?
**A:**
- **MySQL** for UserService, ConsentService, LogMonitoringSystem, KycManagementService, NotificationSystem: These store relational, schema-stable data with foreign-key style relationships and require ACID transactions. Consent approval, for example, needs to atomically update the consent record and the status — a transaction boundary that MySQL handles cleanly.
- **MongoDB** for BankService: Banks receive KYC data as `Map<String, Object>` — different banks may request different document combinations. The shape of KYC data is not fixed. A document store is more natural than adding nullable columns to a relational schema every time a new document type is added. `BankCustomerKycData` stores `kycData` as a MongoDB document.

---

### Q31: How is database schema managed?
**A:** Flyway is used for all relational services. The ConsentService has `V1__initial_schema.sql` which creates the `consents` table with an index on `(user_id, bank_id)`. `spring.jpa.hibernate.ddl-auto` is set to `validate` or `none` in production profiles — Hibernate does not modify the schema. This ensures that:
1. Schema changes are version-controlled in source code.
2. Deployments are repeatable and auditable.
3. Accidental schema drops or columns changes cannot happen from misconfigured JPA settings.

---

### Q32: Why does the consents table have an index on (user_id, bank_id)?
**A:** The most common query pattern is `findByUserIdAndBankId()` — looking up a specific consent for a customer at a specific bank. Without the composite index, this requires a full table scan. As the consents table grows to millions of records, the query without an index degrades to O(n). The composite index makes it O(log n) for lookups.

---

### Q33: Why is consent stored twice — once in BankService and once in ConsentService?
**A:** They serve different purposes and different bounded contexts:
- `ConsentService.ConsentRecord` is the **authority** — it tracks the user-facing consent lifecycle (PENDING → APPROVED/REJECTED), holds the OTP for action, and is the source of truth for consent state.
- `BankService.Consent` is a **local replica** — the bank needs to know the status of its own consent requests (CONSENT_PENDING → KYC_PENDING → ACTIVE). It is updated asynchronously via Kafka events and allows BankService to operate independently without synchronous calls to ConsentService for status checks.

This is the CQRS (Command Query Responsibility Segregation) pattern — separate read models for each consumer of the data.

---

## 7. API Gateway & Routing

### Q34: How does the API Gateway route requests to microservices?
**A:** Routes are defined in `application.yml` under `spring.cloud.gateway.server.webflux.routes`. Each route has:
- **id**: logical name
- **uri**: `lb://SERVICE-NAME` — LoadBalancer URI resolved via Eureka
- **predicates**: path pattern like `Path=/user/**`
- **filters**: e.g., `DedupeResponseHeader` to remove duplicate CORS headers

The `JwtFilter` is a `GlobalFilter` with `Ordered.HIGHEST_PRECEDENCE`, meaning it runs before all route-level filters and before the request is routed at all.

---

### Q35: How does rate limiting work?
**A:** Rate limiting is configured using `spring-boot-starter-data-redis-reactive` and Spring Cloud Gateway's `RequestRateLimiter` filter. The key resolver bean `visitorKeyResolver` uses the `X-Visitor-Id` header value as the rate limit bucket key:
```java
return exchange -> Mono.justOrEmpty(
    exchange.getRequest().getHeaders().getFirst(Constants.VISITOR_ID));
```
This means rate limits are per-visitor (browser fingerprint / device), not per IP, which is more accurate for clients behind NAT. Rate limit parameters (replenish rate, burst capacity) are stored in Redis.

---

### Q36: What is the HMAC configuration in the gateway used for?
**A:** `HmacConfig` creates a `SecretKeySpec` bean for HMAC-SHA256 signing. This would be used to sign or verify inter-service request payloads, ensuring that requests arriving at internal services actually came from the gateway and haven't been crafted by an attacker who can reach internal service ports directly. The `${APIGATEWAY_SECURITY_SECRET_KEY}` is injected from environment variables.

---

### Q37: What is the Correlation ID pattern and why is it important?
**A:** Every request gets an `X-Correlation-Id` header assigned in the gateway's `JwtFilter`:
```java
String correlationId = request.getHeaders().getFirst("X-Correlation-Id");
if (correlationId == null || correlationId.isBlank()) {
    correlationId = UUID.randomUUID().toString();
}
```
This ID propagates through all downstream service calls and appears in every Kafka log event. When a production incident occurs, you search the centralized log store for a single correlation ID and get the complete request trace across all services — without a distributed tracing tool like Jaeger (though that could be added). It is the minimum viable distributed tracing.

---

## 8. Redis Usage

### Q38: What are all the Redis key patterns used across the system?
**A:**

| Key Pattern | TTL | Purpose | Service |
|---|---|---|---|
| `{email}` | 3 min | OTP value store | UserService, BankService, DigiLockerService |
| `otp_attempts:{key}` | 15 min | OTP failed attempt counter | All OTP services |
| `otp_locked:{key}` | 15 min | Brute-force lockout flag | All OTP services |
| `consent_otp:{consentId}` | 3 min | Consent action OTP | ConsentService |
| `consent_otp_attempts:{consentId}` | 15 min | Consent OTP attempt counter | ConsentService |
| `consent_otp_locked:{consentId}` | 15 min | Consent OTP lockout | ConsentService |
| `blacklist:{jti}` | Remaining token TTL | Revoked JWT token | UserService, BankService, Gateway |
| `kyc-token:{userId}` | Configurable | Cached KYC access token | KycManagementService |
| WebSocket session keys | Session-scoped | Multi-instance user→instance mapping | NotificationSystem |

---

### Q39: Why is the OTP key the email address itself, not `otp:{email}`?
**A:** In UserService and BankService, the email is used directly as the Redis key for the OTP value. The OTP is set with `redisTemplate.opsForValue().set(key, otp, OTP_TTL)` where `key = email`. This means checking if an OTP exists for an email is just a `get()` on the email key — simple and direct. The separate `otp_attempts:{email}` and `otp_locked:{email}` keys provide the brute-force tracking without polluting the OTP value key.

---

### Q40: How does the NotificationSystem use Redis for multi-instance coordination?
**A:** When multiple NotificationSystem instances run (horizontal scaling), a WebSocket connection exists only on one instance. If a Kafka consumer on instance A receives a notification for a user connected to instance B, it needs to route cross-instance. The `RedisSessionRegistry` stores `userId → instanceId` in Redis. When `NotificationServiceImpl.processNotification()` runs:
1. Look up `targetInstanceId = sessionRegistry.getInstanceForUser(targetId)`
2. If it matches the local `instanceId` → push directly via STOMP `SimpMessagingTemplate`
3. If it's a different instance → publish to `notify:{targetInstanceId}` Redis Pub/Sub channel
4. The `RedisNotificationSubscriber` on the target instance receives it and delivers it to the connected WebSocket session

---

## 9. KYC Domain & Business Logic

### Q41: What is the KYC status lifecycle for a user?
**A:**
```
KYC_PENDING (after registration)
     ↓ DigiLocker verification
  ACTIVE (KYC verified, user can share with banks)
```
Stored in `UserStatus` enum. User service updates status when it consumes `KycVerificationSuccessEvent`.

### Q42: What is the consent status lifecycle on the BankService side?
**A:**
```
CONSENT_PENDING  (after bank initiates KYC)
     ↓ User approves consent (Kafka: consent-response-topic)
KYC_PENDING      (waiting for KYC data delivery)
     ↓ KYC data delivered (Kafka: kyc-data-topic)
  ACTIVE          (bank has received KYC data)
     
CONSENT_PENDING → KYC_REJECTED (user rejects consent)
ACTIVE → ACTIVE_OVERRIDE (admin bypass)
```

### Q43: What documents can a bank request?
**A:** Banks specify documents in `BankKycInitiateRequest.requestedDocuments` using the `DocumentType` enum from KycCommons:
- `AADHAAR` — Aadhaar number
- `PAN` — PAN card number
- `ADDRESS_PROOF` — Address from DigiLocker data
- (Also: `DRIVING_LICENSE`, `VOTER_ID`, `PASSPORT` are defined in the enum for future extension)

The consent record stores the requested document types as a JSON array in the database, and the KycManagementService filters the actual data to only return requested fields.

---

### Q44: What is the KYC token used in KycManagementService?
**A:** `KycTokenResponseDto` is a time-limited access token generated by `KycService.getKycToken()` and cached in Redis. It is distinct from the JWT auth token. It represents a user's permission grant for a bank to call `GET /api/kyc/data/{token}` and fetch their KYC data. The token contains `allowedData` (list of fields), `issuedAt`, and `expiresAt`. After the bank fetches data using this token, the `JwtParserUtil` validates it, extracts the `userId` and `requestedFields`, and then blacklists the token's `jti` to prevent reuse (one-time use token).

---

## 10. Consent Management Flow

### Q45: What prevents a user from accepting a consent they previously rejected?
**A:** In `ConsentServiceImpl`:
1. `sendConsentOtp()` checks `if (record.getConsentStatus() == ConsentStatus.REJECTED)` → throws `PreviouslyRejectedConsentException`.
2. `submitConsent()` also checks `if (record.getConsentStatus() == ConsentStatus.REJECTED)` → throws the same exception before OTP verification.

The design is deliberately irreversible for rejections — this prevents social engineering scenarios where a bank pressures a user to change their mind repeatedly.

---

### Q46: What is the consent expiry mechanism?
**A:** When consent is approved in `approveConsent()`:
```java
record.setExpiryAt(LocalDateTime.now().plusDays(2));
```
The consent is active for 2 days. When `getConsent()` is called:
```java
if (record.getExpiryAt().isBefore(LocalDateTime.now())) {
    record.setConsentStatus(ConsentStatus.EXPIRED);
    record.setActive(false);
    consentRepository.save(record);
    throw new ConsentExpiredException("Consent has expired.");
}
```
This is a lazy expiry check — expiry is set at approval time, but the status update to `EXPIRED` only happens when the consent is queried. For high-volume systems, a scheduled job would proactively expire consents, but the correctness guarantee is the same.

---

## 11. OTP & Authentication Flow

### Q47: How does the OTP-based authentication compare to password-based authentication? What are the tradeoffs?
**A:**

| Aspect | OTP-based (This System) | Password-based |
|---|---|---|
| Credential storage | No passwords stored; only short-lived OTPs in Redis | Hashed passwords in DB (bcrypt, etc.) |
| Phishing risk | Lower — OTP expires in 3 minutes | Higher — stolen password persists indefinitely |
| Account takeover | Requires email access | Requires password crack or leak |
| UX friction | Email round-trip per login | Single credential entry |
| Brute force | Redis lockout after 3 attempts | bcrypt slows brute force; lockout needed |
| Implementation | Kafka + Redis + EmailService | Spring Security + PasswordEncoder |

The OTP approach was chosen for a financial KYC system because it eliminates the risk of password database breaches — there is nothing to steal.

---

### Q48: What happens if the OTP email is never delivered?
**A:** The OTP is stored in Redis with a 3-minute TTL regardless of email delivery. If the email is lost (spam filter, delivery delay), the user can request a new OTP. When a new OTP is requested, `generateAndSendOtp()` overwrites the Redis key with a fresh OTP and resets the attempts counter (`redisTemplate.delete("otp_attempts:" + email)`). The old OTP is overwritten and immediately invalid.

---

## 12. Notification System

### Q49: How does the WebSocket notification system work?
**A:** The NotificationSystem uses STOMP over WebSocket (Spring's `SimpMessagingTemplate`):
1. Frontend connects to `ws://host/ws` with a JWT query parameter.
2. `JwtChannelInterceptor` validates the JWT on STOMP `CONNECT`.
3. The user subscribes to `/user/queue/notifications`.
4. When a Kafka `NotificationEvent` arrives, `NotificationServiceImpl.processNotification()` saves it to MySQL as `PENDING`, then:
   - Checks if the target user is connected to this instance (via Redis session registry).
   - If yes: pushes via `messagingTemplate.convertAndSendToUser()`.
   - If no: publishes to Redis Pub/Sub channel `notify:{targetInstanceId}`.
5. The correct instance receives it from Redis and delivers it to the WebSocket session.
6. For offline users: `sendOfflineNotifications()` delivers all PENDING notifications when they reconnect.

---

### Q50: How are offline notifications handled?
**A:** When a user reconnects and authenticates via WebSocket, `sendOfflineNotifications(targetId)` is called. It queries `notificationRepository.findByTargetIdAndStatus(targetId, NotificationStatus.PENDING)` to retrieve all undelivered notifications and pushes them in bulk to the reconnected user's queue.

---

## 13. AI Service Integration

### Q51: What does the AI Service do?
**A:** The `AiService` integrates with the Groq API to run inference on `llama-3.3-70b-versatile` (Meta's LLaMA 3.3 70B model). The `GroqController` exposes a `POST /ai/prompt` endpoint that accepts a `PromptDto` (systemPrompt + userMessage) and returns the LLM's response. In the KYC context, this would be used for a compliance assistant chatbot — bank officers or admins could ask questions about KYC regulations or request summaries of audit logs.

---

### Q52: What security or reliability measures are in the AI Service?
**A:**
1. **API key guard**: `callGroqApi()` checks `if (apiKey == null || apiKey.isBlank())` and throws `IllegalStateException` with a clear message, rather than making an unauthenticated request.
2. **Timeouts**: The `RestTemplate` is configured with explicit connect timeout (5s) and read timeout (15s) via `RestTemplateBuilder`. Long LLM inference cannot block threads indefinitely.
3. **Error wrapping**: Exceptions from the HTTP call are caught and re-thrown as `RuntimeException("AI inference invocation failed")` with the original cause, so the calling code can handle them appropriately.
4. **Global exception handler**: `GlobalExceptionHandler` returns structured `ApiErrorResponse` JSON for all uncaught exceptions.

---

## 14. Spring Boot & Java Internals

### Q53: How is `@KafkaListener` configured to handle different message types?
**A:** Each `@KafkaListener` specifies the topic and group ID:
```java
@KafkaListener(topics = KafkaConstants.CONSENT_REQUEST_TOPIC, groupId = "consent-service-group")
public void consumeConsentRequest(ConsentRequestEvent event)
```
Spring Kafka uses a `KafkaMessageListenerContainer` configured with a `JsonDeserializer` that maps the JSON payload to the method parameter type. The `KafkaConfig` classes in each service configure deserializer properties including trusted packages to prevent untrusted deserialization.

---

### Q54: Why use `@RequiredArgsConstructor` (Lombok) instead of `@Autowired`?
**A:** `@RequiredArgsConstructor` generates a constructor that injects all `final` fields. This is the recommended Spring practice over field injection (`@Autowired`) because:
1. Dependencies are explicit and immutable after construction.
2. Classes can be unit-tested by simply passing mock objects to the constructor — no Spring context needed.
3. No reflection required; the bean is a plain Java object from Spring's perspective.
4. It prevents circular dependency issues that `@Autowired` on fields can mask.

---

### Q55: Why is `GlobalFilter` with `Ordered.HIGHEST_PRECEDENCE` used for `JwtFilter`?
**A:** Spring Cloud Gateway processes filters in a chain based on order. `Ordered.HIGHEST_PRECEDENCE` = `Integer.MIN_VALUE`, meaning this filter runs first, before any route-specific filters, before load balancer resolution, before anything else. This is necessary because:
- If a request reaches route resolution before JWT validation, there is a window where unauthenticated requests could be routed internally.
- Setting highest precedence ensures JWT validation is the first gate every request must pass.

---

### Q56: What is `ReactiveStringRedisTemplate` and why does the gateway use it instead of `StringRedisTemplate`?
**A:** The API Gateway is built on Spring WebFlux (reactive, non-blocking). Using blocking `StringRedisTemplate` in a reactive application would block a Netty I/O thread, defeating the purpose of reactive programming and potentially causing deadlocks. `ReactiveStringRedisTemplate` returns `Mono<Boolean>` and `Mono<String>`, which integrate naturally into the reactive `Mono<Void> filter(...)` pipeline without blocking. The `flatMap` chain in `JwtFilter` preserves the non-blocking nature end-to-end.

---

### Q57: What is a `JPA AttributeConverter` and how is it used here?
**A:** `AttributeConverter<X, Y>` is a JPA interface with two methods:
- `convertToDatabaseColumn(X attribute)` — called before persisting; returns the DB-safe value Y.
- `convertToEntityAttribute(Y dbData)` — called after fetching; returns the Java-side value X.

`StringCryptoConverter implements AttributeConverter<String, String>` uses `EncryptionUtil.encrypt()` and `decrypt()`. Fields annotated with `@Convert(converter = StringCryptoConverter.class)` (like `aadhaarNo`, `pan`, `phone`) are automatically encrypted before SQL `INSERT`/`UPDATE` and decrypted after SQL `SELECT`. The application code works with plaintext strings; encryption is completely transparent at the persistence layer.

---

### Q58: How does `SecureRandom` improve OTP security over `Random`?
**A:** `java.util.Random` is a linear congruential generator — predictable once a few outputs are observed. `java.security.SecureRandom` uses a cryptographically secure pseudo-random number generator (OS entropy source on Linux: `/dev/urandom`). For a 6-digit OTP:
- With `Random`: statistical attack could reduce search space significantly.
- With `SecureRandom`: the full 10^6 search space must be exhausted, and the 3-attempt lockout makes brute force infeasible.

`SecureRandom` is registered as a Spring `@Bean` in each service's config, allowing it to be shared and injected.

---

## 15. Docker & Kubernetes

### Q59: How is the Docker Compose environment structured?
**A:** The `docker-compose.yml` has:
1. **Infrastructure layer**: `mysql`, `mongodb`, `redis`, `zookeeper`, `kafka` — all with health checks.
2. **Application layer**: Each microservice depends on `discovery-service` (started) + relevant infra services (healthy).
3. **Health checks**: MySQL uses `mysqladmin ping`, MongoDB uses `mongosh --eval db.adminCommand('ping')`, Redis uses `redis-cli ping`, Kafka checks port 29092 with `nc`.
4. **Dependency ordering**: `depends_on` with `condition: service_healthy` prevents services from starting before their databases and brokers are ready.
5. **Named volumes**: `mysql-data` and `mongodb-data` persist data across container restarts.

---

### Q60: What Kubernetes resources are deployed?
**A:** Based on the deployment structure under `deploy/k8s/`:
- `Namespace` (`kyc-system`)
- `Secrets` (JWT secret, DB passwords, encryption keys — base64 encoded)
- `Deployment` for each microservice
- `Service` for each deployment (ClusterIP internal; NodePort/LoadBalancer for gateway)
- `HorizontalPodAutoscaler (HPA)` — auto-scales pods based on CPU/memory metrics
- `PodDisruptionBudget (PDB)` — ensures minimum replicas during rolling updates
- `NetworkPolicy` — restricts inter-pod traffic (only allowed paths)
- `Ingress` — TLS termination at the edge

Container security hardening in Dockerfiles: non-root `appuser` (UID 10001), dropped Linux capabilities, JVM container support flags (`-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0`).

---

### Q61: Why use Kustomize instead of plain `kubectl apply`?
**A:** Kustomize allows environment-specific overlays (dev/staging/prod) without duplicating YAML. Base resources define the common structure; overlays override specific values like replica counts, image tags, or environment-specific secrets. This means the same base manifests are used across environments, reducing drift. `kubectl apply -k deploy/k8s/` applies the Kustomize-processed manifests in one command.

---

## 16. Testing & Code Quality

### Q62: What types of tests does the project have?
**A:** Each service has a test class (e.g., `BankServiceTests`, `ConsentServiceTests`, `JwtFilterTests`). The `JwtFilterTests` in ApiGateway tests the JWT filter logic with mocked `JwtService` and `KafkaLogProducer`. The ApiGateway's `application.yml` has a `test` profile that:
- Disables Eureka (`eureka.client.enabled: false`)
- Sets Kafka to localhost:9092

This allows unit/integration tests to run without a full infrastructure stack.

---

### Q63: How would you unit test the ConsentService's OTP verification?
**A:** You would mock `StringRedisTemplate` and `ConsentRepository`:
```java
when(redisTemplate.opsForValue().get("consent_otp:consentId")).thenReturn("123456");
when(redisTemplate.hasKey("consent_otp_locked:consentId")).thenReturn(false);
when(consentRepository.findById("consentId")).thenReturn(Optional.of(pendingRecord));
// Call submitConsent with correct OTP
// Assert consentKafkaProducer.sendConsentResponseEvent() was called with APPROVED status
```
The business logic is fully testable in isolation because all collaborators are constructor-injected interfaces.

---

## 17. Fault Tolerance & Resilience

### Q64: What happens if ConsentService is down when a bank initiates KYC?
**A:** `KycOrchestrationService` publishes to `consent-request-topic` via `KafkaTemplate`. Kafka persists the message on the broker. ConsentService is not needed at publish time — the message waits in the topic. When ConsentService recovers, it resumes consuming from its last committed offset. The consent flow resumes automatically without data loss. The only user-visible effect is a delay in receiving the consent notification.

---

### Q65: What happens if the UserFeignClient call fails during KYC initiation?
**A:** In `KycOrchestrationService.initiateKyc()`:
```java
try {
    userDto = userFeignClient.getUserDetails(req.getEmail());
    if (userDto == null) throw new UserNotFoundException(...);
} catch (Exception e) {
    kafkaLogProducer.logError("INITIATE_KYC_FAILED", ...);
    throw new UserNotFoundException("User not found in system. Consent cannot be accepted.");
}
```
The exception is caught, logged to Kafka (for audit), and re-thrown as a domain exception. The bank's API call returns a 404 response. No partial state is created — the Kafka event to ConsentService is only published after the user lookup succeeds. This follows the fail-fast principle.

---

### Q66: What would you add to improve resilience further?
**A:** Key additions for a production deployment:
1. **Circuit Breaker** (Resilience4j) on all Feign clients — prevent cascading failures when UserService is degraded.
2. **Idempotency keys** on Kafka consumers — currently, if a consumer crashes after processing but before committing the offset, it re-processes the event. Making `consumeConsentRequest()` idempotent (check if consent ID already exists) would prevent duplicate records.
3. **Saga pattern** for the multi-step KYC initiation flow — currently a partial failure (Feign succeeds, Kafka publish fails) could leave the `Consent` record in `CONSENT_PENDING` without the ConsentService ever knowing. An outbox pattern would solve this.
4. **Dead Letter Queue handling** — implement a DLQ processor that alerts on-call engineers when messages in the DLT require manual intervention.

---

## 18. Observability & Logging

### Q67: How does the logging architecture work?
**A:** Every service has a `KafkaLogProducer` with three methods: `logInfo()`, `logWarning()`, `logError()`. Each publishes a `LogEventDTO` to `log-info`, `log-warning`, or `log-error` Kafka topic respectively. The `LogEventDTO` contains: `serviceId`, `eventType`, `level`, `occurredAt`, and `payload` (a `Map<String, Object>` for structured context).

`LogMonitoringSystem` is a dedicated consumer that batch-processes these events (`List<LogEventDTO>`) and persists them to MySQL's `log_entity` table. It also has a `ThreatAssessment` entity, suggesting it can analyze log patterns for anomalies (e.g., repeated `UNAUTHORIZED_ACCESS` events from the same IP).

---

### Q68: What is the advantage of Kafka-based logging over direct database writes?
**A:**
1. **Non-blocking**: Services don't wait for the log write to complete. `kafkaLogProducer.logInfo(...)` is fire-and-forget.
2. **Decoupled**: If the log database is slow or down, services continue operating. Logs are buffered in Kafka.
3. **Fan-out**: The same log events could be consumed by a SIEM system, an alerting service, and the database simultaneously using different consumer groups — without changing any producing service.
4. **Ordering**: Kafka provides ordered delivery within a partition, so logs from a single service appear in sequence.

---

### Q69: How does Prometheus monitoring work?
**A:** The API Gateway exposes `/actuator/prometheus` via `management.endpoints.web.exposure.include: health,info,prometheus`. Spring Boot Actuator with Micrometer automatically exports JVM metrics, HTTP request counts, response times, and custom counters. A Prometheus server scrapes this endpoint. The `management.metrics.tags.application: ${spring.application.name}` tag labels all metrics with the service name, allowing per-service dashboards in Grafana.

---

## 19. Behavioral / HR Questions Tied to the Project

### Q70: Why did you build this project? What problem were you solving?
**A:** *(Personalize)* The Indian financial system has real inefficiencies around KYC — every institution duplicates the process. I wanted to design a production-grade backend that shows how a centralized approach would work using modern distributed systems patterns: event-driven architecture, microservices, and proper security. The project also gave me hands-on experience with every layer of a production backend: API gateway design, Kafka event choreography, database encryption, Kubernetes deployment, and audit logging.

---

### Q71: What was the most challenging part to implement?
**A:** The multi-instance WebSocket notification routing was the most architecturally interesting challenge. When you horizontally scale the NotificationSystem, a WebSocket connection exists on exactly one pod, but Kafka delivers the message to any pod via round-robin. I solved this with Redis Pub/Sub as the cross-instance message bus: each pod subscribes to its own `notify:{instanceId}` channel, and the session registry in Redis maps `userId → instanceId`. The result is O(1) message routing regardless of how many pods are running.

---

### Q72: What would you do differently if you rebuilt this?
**A:** A few things:
1. **Outbox pattern** for the Consent flow — atomically write the Kafka event to a database outbox table in the same transaction as the consent record update, then have a separate publisher read from the outbox. This guarantees exactly-once semantics between DB writes and Kafka.
2. **OpenAPI/Swagger specs** — API contracts documented before implementation, not after.
3. **Testcontainers** for integration tests — start real MySQL, Kafka, and Redis containers in tests instead of mocking them, for higher fidelity.
4. **Event sourcing** for the KYC status history — the current design has snapshots but loses intermediate state transitions. Event sourcing would make the full audit trail queryable.

---

### Q73: How would this system handle 10 million users?
**A:**
- **Horizontal scaling**: Each microservice is stateless. Add more pods behind the load balancer.
- **Kafka partitioning**: Increase topic partitions and consumer group members proportionally. KYC initiation events keyed by `userId` ensure a user's events stay ordered on one partition.
- **Redis Cluster**: Replace single-node Redis with Redis Cluster for OTP and blacklist storage.
- **Database sharding**: MySQL read replicas for query-heavy services; shard `users` table by `userId` range.
- **MongoDB**: Already horizontally scalable via sharding on `userId`.
- **Caching**: KYC entities don't change after verification — they can be cached in Redis with long TTLs to reduce MySQL load.

---

## 20. Tricky / Deep-Dive Questions

### Q74: Can a bank receive another bank's customer's KYC data?
**A:** No — multiple layers prevent it:
1. **Consent is bank-specific**: `ConsentRecord` and `Consent` entities store `bankId`. A `ConsentResponseEvent` carries the `bankId` that the consent was for. `KycDataEvent` also carries `bankId`.
2. **BankService consumer validates**: `BankService.KycDataKafkaConsumer` calls `consentRepository.findByUserIdAndBankId(userId, bankId)` — a consent must exist for that specific bank. If Bank B somehow received a Kafka event for Bank A's consent, the lookup would return empty and the data would be dropped with a warning log.
3. **API-level insulation**: `BankService.fetchKycData()` calls `repo.findByUserIdAndBankId(globalId, bankId)` — the bank's own token's `bankId` claim is used, so Bank B cannot fetch data stored for Bank A.
4. **JWT claims**: The bank's JWT contains its `bankId`. The gateway injects `X-Bank-Id` header, which downstream services use — a bank cannot claim a different `bankId` without a valid token for that bank.

---

### Q75: What happens if the same `ConsentResponseEvent` is delivered twice to KycManagementService?
**A:** Currently, `ConsentResponseConsumer` does not check whether a `KycDataEvent` for the same `consentId` was already published. If Kafka delivers the event twice (consumer crash before offset commit), KycManagementService would publish `KycDataEvent` twice. BankService would then overwrite the MongoDB document with the same data (essentially idempotent for `save()`) and update the consent status to `ACTIVE` again (already `ACTIVE`, so harmless). The practical impact is minimal but the right fix is an idempotency check: `if (kycDataAlreadySentForConsentId(event.getConsentId())) return;`.

---

### Q76: If a user's email changes, what breaks?
**A:** The system stores email in `UserEntity` and uses email as the OTP delivery channel and the initial lookup key. After the design fix (using `userId` as the persistent identifier), a change to email would:
1. Update `UserEntity.email` in MySQL.
2. Automatically fix OTP delivery (always fetched fresh from UserService via Feign).
3. Have no effect on bank or consent records — they store `userId`, not email.

However, `ConsentService.requestConsent()` still fetches the email via `userFeignClient.getUserDetailsById()` for OTP delivery, so the email update propagates to consent OTP delivery immediately. The only risk is if an email is in a Kafka event's payload that hasn't been consumed yet — that stale email would be used for that specific delivery.

---

### Q77: How would you add a new document type (e.g., Voter ID) to the platform?
**A:**
1. Add `VOTER_ID` to the `DocumentType` enum in KycCommons and release a new version.
2. Update `DigilockerServiceImpl.processVerification()` to populate `voterIdNumber` in the `DigiLockerDataFetchedEvent`.
3. Add `voterIdNumber` field to `KycRecord` entity and create a Flyway migration to add the column.
4. Update `KycKafkaConsumer` to map the new field.
5. Update `ConsentResponseConsumer` to filter and include `VOTER_ID` in `kycData` map when requested.
6. Update `KycEntity` and its `filterEntityFields()` method in `KycService`.
7. No changes needed to Kafka topics, ConsentService, or BankService — they handle `DocumentType` generically.

The KycCommons shared library is the single change point for new document types, demonstrating the value of the centralized contract.

---

### Q78: Why does KycManagementService have both `KycEntity` and `KycRecord`? What is the difference?
**A:**
- **`KycEntity`** (keyed by `userId`): The authoritative KYC profile. Stores Aadhaar, PAN, driving license, address, and verification status. This is what banks access via the KYC token API. It is a denormalized, quick-lookup record.
- **`KycRecord`** (keyed by `aadharNumber` or `mobileNumber`): The raw data record populated from the DigiLocker event. Stores full name, DOB, mobile number, and address in a more normalized form. It is used for the user-facing profile display (`getUserProfile()` enriches `KycEntity` with name/DOB from `KycRecord`).

This separation allows the bank-access data model to evolve independently of the user-profile display model.

---

### Q79: The consent expiry is set to 2 days. What would happen if a bank tries to access KYC data 3 days after consent approval?
**A:** The bank doesn't directly use the consent expiry to gate data access. Once KYC data is delivered via `KycDataEvent`, it is stored in BankService's MongoDB as `BankCustomerKycData` permanently. The 2-day expiry controls whether the ConsentService considers the consent `ACTIVE` for new access requests. If the bank queries `GET /consents/{userId}` through ConsentService after expiry, it gets a `ConsentExpiredException`. But `BankService.fetchKycData()` reads from its own MongoDB copy — it doesn't re-check consent expiry for data already delivered. For a production system, you would add a re-consent flow for data access after expiry.

---

### Q80: What is the `VisitorIdFilter` in the API Gateway for?
**A:** The `VisitorIdFilter` is a `GlobalFilter` that ensures every request has an `X-Visitor-Id` header. This header is used as the rate limit key by `visitorKeyResolver`. Browser fingerprinting libraries generate a stable, unique visitor ID that persists across IP changes (useful for mobile users who switch between WiFi and cellular). Using the visitor ID for rate limiting is more accurate than IP-based limiting, which fails under NAT. If the header is absent, the filter can either reject the request or assign a fallback key — preventing the rate limiter from treating all header-less requests as a single bucket.

---

*This document was generated from a full codebase analysis and covers implementation details, design decisions, tradeoffs, and domain knowledge. For interview prep: understand not just what the code does, but why each design choice was made.*
