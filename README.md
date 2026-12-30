# FitAI

A React client and five Spring services log workouts and generate recommendations asynchronously. The service registry is Eureka. PostgreSQL stores user profiles. MongoDB holds activities and recommendations in separate databases.

```mermaid
flowchart LR
  React -->|Keycloak access token| Gateway
  Gateway --> User --> PostgreSQL
  Gateway --> Activity
  Activity -->|document + pending flag| MongoDB
  MongoDB --> Relay
  Relay -->|mandatory publish + confirm| RabbitMQ
  RabbitMQ --> AI
  AI --> Gemini
  AI -->|insert once per activity| Recommendations
  AI -->|reject without requeue| DLX --> DLQ
  Gateway --> AI
```

## Reproduce

Use JDK 21 and Maven 3.9.12. The AI and user modules target Java 17 bytecode, others 21. Use Node 22 for the frontend. Commands assume a fresh checkout without a local .env.

```sh
for m in aiservice activityservice userservice gateway eureka; do
  mvn -B -ntp -f "$m/$m/pom.xml" clean verify || exit 1
done
cd frontend/fitai-react
npm ci --ignore-scripts
npm run build
```

The user-service context test uses H2. For the integration test start disposable, empty RabbitMQ 3.13 and MongoDB 7 instances on loopback ports 5672 and 27017. Use the broker's local guest account and no Mongo credentials only in that isolated environment. Set FIT_INTEGRATION=true and run `mvn -f aiservice/aiservice/pom.xml -Dtest=BrokerIntegrationTest test`. The test uses fit.test.activities, fit.test.events and fit_test. It publishes twice, checks the stored row, and verifies malformed payload delivery to the dead-letter queue. Gemini is mocked. The pull-request workflow supplies both service containers. Existing deployment automation runs on main, separately from this workflow.

For interactive development configure a private local .env from .env.example. Use `docker compose up -d` for the local backing services on a trusted development machine. Match DB_URL, DB_USERNAME, DB_PASSWORD, MONGODB_URI and RABBITMQ_URI to those instances. Only localhost, 127.0.0.1 and the Compose rabbitmq hostname accept plain AMQP. Use amqps with trusted certificates elsewhere. Set KEYCLOAK_ISSUER_URI to the exact issuer, normally http://localhost:8080/realms/fitai-db. Configure a public fitai-frontend client with authorization code flow and PKCE, redirects limited to localhost:5173, and a hardcoded audience mapper for fitai-api on access tokens. Set KEYCLOAK_AUDIENCE consistently. The setup script alone does not configure that mapper. Supply KEYCLOAK_ADMIN_PASSWORD to the user service for registration. Replace admin access with a restricted service account before external use. Newly registered email addresses start unverified.

Set GEMINI_MODEL to an available deployment and supply GEMINI_API_KEY only to the AI service. The default model may be unavailable. From each nested module folder run `mvn spring-boot:run`, starting eureka first. Run `npm start` in frontend/fitai-react. Gateway defaults to port 9090. Do not submit real health data in demos.

## Contracts and smoke check

- POST /api/users/sync binds a local user to the Keycloak subject. Email collisions require explicit reconciliation. Profile and validation paths use the subject ID.
- POST /api/activities accepts e.g. `{"type":"RUNNING","duration":20,"caloriesBurned":0,"startTime":"2026-01-01T08:00:00"}`. Use a bearer access token. The server selects the subject. Duration is 1–1440 minutes. Zero calories invokes an estimate. GET the collection and /api/activities/{id} as the owner. A different subject should receive 404 on the item.
- GET /api/recommendations/activity/{id} returns 404 until available or for non-owners. GET /api/recommendations/user/{subject} rejects another subject with 403. Close and reopen the UI entry to retry.
- An activity insert includes publishPending=true. A five-second fixed-delay relay selects up to 25 oldest pending rows. It clears the flag only after a broker ACK without a mandatory return. An absent flag on a legacy row never triggers automatic publication. Index activities by (publishPending, createdAt) and recommendations by activityId and userId before scaling. Monitor oldest pending age because poison rows can stall a batch.
- JSON v1 uses AMQP schemaVersion=1 (absent accepted for legacy senders), messageId equal to activity id, exchange fitness.exchange, key activity.routing and queue activity.queue. The body includes id, userId, type, duration, caloriesBurned and optional additionalMetrics. Consumer limit 32 KiB. Broker writers are trusted. Restrict access per vhost.
- Transient provider and selected datastore failures have three attempts with 250/500 ms backoff. Invalid inputs and permanent provider errors are rejected immediately. Exhaustion rejects without requeue. The dead-letter exchange fitness.exchange.dead routes activity.routing to activity.queue.dead. MongoDB insert with deterministic _id guards concurrent results. Concurrent deliveries can still incur more than one billable provider call. HTTP submission retries can create another activity.

## Migration, recovery and rollback

The existing queue cannot be redeclared with different arguments. Stop publishers and consumers, export definitions, drain or move outstanding messages safely and arrange a coordinated queue migration with the new DLX arguments. Verify routing before restarting both services. Audit legacy duplicate activityId values first. No automatic queue deletion or migration is included.

Check /actuator/health/liveness and /actuator/health/readiness on ports 8082 and 8083. Readiness includes MongoDB and RabbitMQ. The internal Micrometer registry tracks activity.publish, recommendation.processing, retries, duplicates, stored and rejected outcomes. Rejections do not prove DLQ arrival. Inspect actual depth through restricted broker management. Preserve original IDs and version when replaying one validated event after remediation. Confirm its result before acknowledging removal from the DLQ. Avoid automatic replay loops and external logging of message bodies.

For rollback pause the relay and listener. Back up pending activity IDs and broker definitions. Reconcile confirmed publishes, recommendations and dead letters before restoring the previous topology and service versions together. Legacy binaries ignore pending flags. Keep access to affected read routes restricted.
