@'
# NPCI Lead / Senior Architect Interview Preparation Plan

**Target Role:** Lead Software Engineer / Technical Architect (Payment Rails & Enterprise Platforms)  
**Target Organization:** National Payments Corporation of India (NPCI) — Mumbai  
**Core Assessment Focus:** Extreme Concurrency, Non-Blocking IO, Financial Ledger Integrity, Event-Driven Resiliency, and Low-Latency Switching.

---

## 1. The 7-Day Structured Sprint

| Day | Domain / Track | Key Focus |
|---|---|---|
| **Day 1** | Java Concurrency & JMM | Hardware caches, CAS, locks, memory fences |
| **Day 2** | NIO & Thread Mechanics | Netty vs. Tomcat, Thread Pools, Context Propagation |
| **Day 3** | Kafka & Stream Semantics | Partitions, EOS, DLQ Topology, Rebalancing |
| **Day 4** | Data Consistency & Locks | DB Isolation, Optimistic/Pessimistic, Idempotency |
| **Day 5** | Distributed Saga & Comp | Orchestration, State Recovery, Bulkheads |
| **Day 6** | Payments System Design (HLD) | 30k TPS Switch, Distributed Rate Limiter |
| **Day 7** | Mock Scenarios & Edge Cases | Ambiguous timeouts, Outages, Verbal Pitch |

---

## Day 1: Core Java Concurrency & JVM Internals

### Objectives
Master low-level JVM behavior and multi-threaded data structures beyond basic syntax.

* **Java Memory Model (JMM):**
  * Hardware CPU store buffers, invalidation queues, and false sharing on 64-byte cache lines.
  * Instruction reordering, happens-before relationship, and the impact of `volatile` memory fences (Acquire/Release semantics).
* **Locking Mechanics & Lock-Free Programming:**
  * Compare-And-Swap (CAS) internals (`Unsafe` / `VarHandle`).
  * `synchronized` transitions (Biased -> Lightweight -> Heavyweight / OS Futex).
  * `ReentrantLock` vs. `StampedLock` (Optimistic read validation: `tryOptimisticRead()`).
  * High-concurrency counters: Why `LongAdder` beats `AtomicLong` under heavy thread contention (cell striping).
* **Garbage Collection (GC) Latency:**
  * G1GC vs. ZGC (Generational ZGC): Sub-millisecond pause guarantees.
  * Tuning pause targets (`-XX:MaxGCPauseMillis`) vs. throughput penalties.
  * Diagnosing Stop-the-World (STW) pauses that drop Kafka heartbeats and trigger spurious consumer group rebalances.

---

## Day 2: NIO, Event Loops & Thread Pool Architecture

### Objectives
Articulate thread allocation, socket lifecycles, and thread pool starvation under latency spikes.

* **Tomcat (Servlet Thread-per-Request) vs. Netty (Reactive EventLoop):**
  * **Tomcat:** Dedicated OS thread per socket connection; bounded worker pools (`maxThreads: 200`). Downstream latency spikes cause immediate thread pool exhaustion.
  * **Netty / Reactive:** Small, fixed pool of event loop threads ($2 \times \text{CPU cores}$) servicing thousands of concurrent non-blocking channels via OS multiplexing (`epoll` / `kqueue` / Java NIO `Selector`).
* **Handoff Mechanics in Asynchronous I/O:**
  * How an event loop thread dispatches an outbound call to a Core Banking System (CBS), releases the thread immediately, and uses an in-memory `Promise`/`CompletableFuture` keyed by a **Correlation ID** to resume when the response bytes arrive.
* **Thread Pool Sizing & Schedulers:**
  * Formula for IO-bound workloads: $N_{\text{threads}} = N_{\text{CPU}} \times (1 + \frac{\text{Wait Time}}{\text{Service Time}})$.
  * Always use **bounded task queues** (`ArrayBlockingQueue`) with explicit rejection execution handlers (`AbortPolicy`, `CallerRunsPolicy`, or dead-letter metrics). Never use unbounded `LinkedBlockingQueue` in financial paths.

---

## Day 3: High-Throughput Messaging & Event Streaming (Kafka)

### Objectives
Design durable, zero-data-loss event pipelines for payment rails.

* **Strict Message Ordering vs. Horizontal Scaling:**
  * Ordering is guaranteed *only within a single partition*.
  * Partition key strategy: Key by `accountNumber` or `userId` to ensure sequential balance mutations while parallelizing load across partitions.
* **Consumer Group Rebalance Management:**
  * Why rebalance storms happen: Slow CBS calls exceed `max.poll.interval.ms`, causing the coordinator to mark the consumer dead.
  * Mitigation: Cooperative Sticky Rebalance Protocol (`CooperativeStickyAssignor`) to avoid stop-the-world partition revocations.
* **Delivery Semantics & Exactly-Once Semantics (EOS):**
  * Idempotent Producer: `enable.idempotence=true`, `acks=all`, `max.in.flight.requests.per.connection <= 5`.
  * Transactional Kafka: `transactional.id` coordinates atomic write-across-topics and offset commits via the two-phase commit transaction coordinator.
* **Poison Pill & Retry Topologies:**
  * Non-blocking retry: `topic.payment.v1` -> `topic.payment.retry.1` (exponential backoff) -> `topic.payment.retry.2` -> `topic.payment.dlq`.
  * Differentiating technical errors (retryable) from business validation rejections (non-retryable).

---

## Day 4: Database Isolation & Financial Ledger Consistency

### Objectives
Ensure ACID compliance and eliminate race conditions in high-volume transaction accounts.

* **Transaction Isolation Levels:**
  * `READ_COMMITTED` vs. `REPEATABLE_READ` vs. `SERIALIZABLE`.
  * Identifying anomalies: Dirty reads, non-repeatable reads, phantom reads, and **Write Skew**.
* **Locking Strategies on Balances:**
  * **Optimistic Locking (`@Version`):** Best for low-contention reads. Retries in application layer if concurrent updates collide.
  * **Pessimistic Locking (`SELECT FOR UPDATE NOWAIT` / `SKIP LOCKED`):** Essential for high-contention sequential account updates. Must use `NOWAIT` to fail fast or timeout rather than hanging worker threads.
* **Double-Debit Prevention & Idempotency Storage:**
  * Fast-path check via Redis/Aerospike, but the definitive guard is an atomic database constraint: `UNIQUE (source_channel, idempotency_key)`.
  * "Act-first-then-check": Perform an atomic `INSERT` into the transaction log catching `DuplicateKeyException` rather than naive "check-then-act" (`find` then `save`).

---

## Day 5: Distributed Saga & Architectural Resiliency

### Objectives
Master distributed transactions across non-XA microservices.

* **Saga Orchestrator vs. Choreography:**
  * **Orchestration:** Central coordinator holding an explicit state machine. Mandated in regulated banking for deterministic auditability and single-point state inspection.
  * **Choreography:** Decentralized event listening. Fails in multi-hop banking due to hidden coupling and cyclic dependency risks.
* **Compensating Transactions (Backward Semantic Recovery):**
  * Rollbacks in distributed systems are forward-running compensating operations (e.g., `reverseBooking` or `releaseHold`).
  * Compensations must execute in strict **reverse order of completion**.
  * Compensating actions must be **idempotent and retryable until success**.
* **Resilience Patterns (Resilience4j):**
  * **Bulkheads:** Partition thread/connection pools per downstream dependency so a slow external KYC vendor cannot starve the core payment path.
  * **Circuit Breakers:** Tripping thresholds, sliding-window call evaluators, half-open trial execution, and fallback strategies.

---

## Day 6: High-Level System Design (HLD) — Scenarios for NPCI

### Scenario 1: Design an Idempotent Payment Switch (30,000 TPS)
1. **Ingress Layer:** Non-blocking API Gateway (Netty/Kong) verifying client TLS (mTLS), token validation, and rate limiting.
2. **Pre-Flight Validation Engine:** Directed Acyclic Graph (DAG) evaluating independent checks concurrently (Format Check -> Velocity Limits in Redis || Account Block check in DB).
3. **Core Processing:** Stateful Orchestration Engine. Persist transaction state in database (`INITIATED`) before firing network calls ("persist-before-publish").
4. **Disbursal / Settlement:** In-thread synchronous invocation or transactional Kafka dispatch to CBS switches.
5. **Reconciliation & EOD:** End-of-day file matching engine comparing local ledger logs against settlement switch clearance dumps.

### Scenario 2: Design a Distributed Rate Limiter / Velocity Checker
* Algorithm selection: Token Bucket vs. Sliding Window Counter.
* Implementation: Redis Lua scripts (`EVAL`) executing atomic `ZADD`, `ZREMRANGEBYSCORE`, and `ZCARD` within a single round-trip to eliminate race conditions.

---

## Day 7: Edge Cases, Chaos Scenarios & Verbal Pitch Framework

### 1. The Ambiguous Network Timeout (The Golden Interview Question)
* **Question:** *"An outbound call to an external payment switch returns a 504 Gateway Timeout or connection reset. Did the transaction fail or succeed? What do you do?"*
* **Response Framework:**
  1. A socket timeout is an **AMBIGUOUS** state, never a definitive failure. Money may have moved.
  2. Never initiate an immediate automatic reversal without verification.
  3. Never cache an ambiguous timeout as a final decline in your idempotency store.
  4. Dispatch an explicit **Transaction Status Inquiry / Verification Query** to the downstream switch using the original transaction reference.
  5. If status remains unresolved, transition the transaction record to `SUSPECT` / `UNRECONCILED` and push to an operations queue for automated EOD file reconciliation or manual maker-checker clearance.

### 2. The Core Pitch: Explaining Architectural Philosophy
When asked about your experience, lead with these principles:
* **"We treat the flow as data, not code":** Workflows are versioned DAGs evaluated by a generic engine; adding or tweaking a business step requires zero code re-compilation.
* **"A business decline is never a technical failure":** A credit score rejection or an insufficient balance is a valid business decision (`COMPLETED_DECLINED`). It terminates cleanly and is never paged as an alert or routed to a dead-letter queue.
* **"Persist before publish":** Never emit an external event or outbound network packet before persisting the state transition locally. State recovery must be deterministic after pod crashes.
'@ | Set-Content -Path .\NPCI_LEAD_INTERVIEW_PREPARATION_PLAN.md