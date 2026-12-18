# Distributed Web Applications, Redux, Part IV

In a typical distributable web application deployment, clients access an application via a single IP address and port (usually 443, or 80 if you're basic), normally resolved from the domain of the target URL.
That request will route to a network switch, that will ultimately route to a gateway with the following responsibilities:

1. Perform a TLS handshake with the client
1. Decrypt the HTTP request
1. Determine a forwarding target and forward the request
1. Encrypt HTTP response from target and deliver to client

We often use the term "load balancing" to refer to step 3, and thus often refer to the gateway as a "load balancer".
Ironically, for the vast majority of distributed web applications, a load balancer does very little actual load balancing.

## Session Affinity

Consider the initial request made by a client.
When that request arrives at the gateway, the load balancer is free to choose a server to which to forward the request, ideally to the server with the lowest estimated load.
After selecting the target server, it forwards the request, and delivers the response back to the client.
If the handling of that request establishes a session, and the target server performs any type of session caching (and it most likely does), we should prefer that the load balancer forward future requests for that session to the same target server.
In other words, the session has an *affinity* for that target server.

While there are several mechanisms by which a load balancer may track session affinity, most rely on HTTP cookies.
If a request arrives with a cookie specifying affinity for a particular server, a load balancer will honor this preference (when possible), bypassing its normal load balancing logic.

In the [previous section](mutability.md), we evaluated a servlet filter that tracks unique request identifiers via a mutable session attribute.
We used our [companion project](README.md) to validate that the implementation is thread-safe.
When testing with multiple servers, our test would load balance initial requests for a client, but would send subsequent requests to the same server.
This was meant to simulate perfect session affinity.

This system generally works well.
However, session affinity might not be honored if the server for which a given session has affinity:

* accepts the request but returns a 503 response, indicating that the target server is temporarily unavailable, perhaps because:
 * the target server is in the process of shutting down
 * the target server is overloaded
 * a dependent resource is temporarily unavailable
* is no longer present, due to scaledown/shutdown or failure
* is present but has failed a health check

In the event that the server to which the associated session has affinity is not available, most load balancers will retry the request using, i.e. failover to, an alternate server target.

Given that several of these conditions are *not* failure conditions, it is reasonable to expect that your distributed container can process a failover request without sacrificing the consistency of the application user state.
After all, high-availability is one of the primary motivations for using a distributed application.
That said, even non-failure conditions can be particularly challenging to accommodate.

Consider a client whose session has affinity for server-X.
Server-X needs to be stopped for scheduled maintenance.
When the gateway receives a request for this session, and it detects that server-X is not available, it needs to choose a new target server.
Let's say it detects server-Y.
However, a concurrent request for the same session arrives soon after.
The cookie tracking its session affinity still indicates an affinity for server-X.
The gateway, noting that server-X is not available, selects a new target server, this time server-Z.
Consequently, the system has 2 requests for the same session being forwarded to 2 different servers.

This is far from an exception case, as the initiating cause was not a failure, but a routine dev-ops procedure.
What do you expect will happen?

Let's use our companion project to see how different servlet containers handle this situation.
The following commands will deploy our test application and filter to a cluster of 4 servers, using 1 client, 2 threads, 100 requests, but where each request has a 10% chance of being directed to a random server, after which subsequent requests will have affinity for that new server.

OpenLiberty (using Hazelcast, using modified configuration):

```bash
$ ./mvnw verify -pl servlet -Dtest.container=openliberty -Dtest.container.compliance=true -Dtest.filter=atomic -Dtest.servers=4 -Dtest.requests=100 -Dtest.threads=2 -Dtest.failover-ratio=0.1 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.368105268S
	Session: VbwsNAeJ0fMUJ20kSmI85Sx
		Recorded request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 12, 11, 14, 13, 15, 16, 15, 16, 15, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 50, 51, 52, 53, 54, 55, 56, 56, 57, 58, 59, 60, 61, 61, 62, 63, 64, 65, 65, 66, 67, 68, 69, 70, 70, 71, 72, 73, 74, 75, 76, 77, 78, 79, 80, 81, 82, 83, 84, 85, 86, 87, 88]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 11, 12, 12, 13, 14, 15, 15, 15, 16, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 50, 51, 52, 53, 54, 55, 56, 56, 57, 58, 59, 60, 61, 61, 62, 63, 64, 65, 65, 66, 67, 68, 69, 70, 70, 71, 72, 73, 74, 75, 76, 77, 78, 79, 80, 81, 82, 83, 84, 85, 86, 87, 88]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64, 65, 66, 67, 68, 69, 70, 71, 72, 73, 74, 75, 76, 77, 78, 79, 80, 81, 82, 83, 84, 85, 86, 87, 88, 89, 90, 91, 92, 93, 94, 95, 96, 97, 98, 99]
	Last request ID:
		server-1: 88
		server-2: 88
		server-3: 88
		server-4: 88
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.368105268S
Lost sessions:
	0
Stale reads (out of 100):
	11
Lost writes (out of 100): server-1
	0
Lost writes (out of 100): server-2
	0
Lost writes (out of 100): server-3
	0
Lost writes (out of 100): server-4
	0
****************************************************************
```

Payara Micro (using Hazelcast):

```bash
$ ./mvnw verify -pl servlet -Dtest.container=payara -Dtest.workarounds=true -Dtest.filter=atomic -Dtest.servers=4 -Dtest.requests=100 -Dtest.threads=2 -Dtest.failover-ratio=0.1 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.439768556S
	Session: 6b454a81d6ba50d829a258c9f9af
		Recorded request IDs: [0, 2, 1, 3, 4, 6, 5, 7, 8, 10, 9, 12, 11, 14, 13, 16, 15, 18, 17, 20, 19, 21, 22, 23, 24, 25, 26, 27, 27, 29, 28, 31, 30, 32, 32, 33, 34, 36, 35, 38, 37, 40, 39, 42, 41, 44, 43, 45, 46, 47, 48, 50, 49, 51, 52, 53, 54, 55, 55, 56, 57, 59, 58, 61, 60, 62, 63, 65, 64, 67, 66, 68, 69, 70, 70, 71, 72, 74, 73, 75, 75, 76, 77, 79, 78, 80, 81, 83, 82, 84, 85, 87, 86, 89, 88, 91, 90, 93, 92, 94]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 27, 28, 29, 30, 31, 32, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53, 54, 55, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64, 65, 66, 67, 68, 69, 70, 70, 71, 72, 73, 74, 75, 75, 76, 77, 78, 79, 80, 81, 82, 83, 84, 85, 86, 87, 88, 89, 90, 91, 92, 93, 94]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64, 65, 66, 67, 68, 69, 70, 71, 72, 73, 74, 75, 76, 77, 78, 79, 80, 81, 82, 83, 84, 85, 86, 87, 88, 89, 90, 91, 92, 93, 94, 95, 96, 97, 98, 99]
	Last request ID:
		server-1: 94
		server-2: 94
		server-3: 94
		server-4: 94
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.439768556S
Lost sessions:
	0
Stale reads (out of 100):
	5
Lost writes (out of 100): server-1
	0
Lost writes (out of 100): server-2
	0
Lost writes (out of 100): server-3
	0
Lost writes (out of 100): server-4
	0
****************************************************************
```

Tomcat (using DeltaManager/Tribes):

```bash
$ ./mvnw verify -pl servlet -Dtest.container=tomcat -Dtest.workarounds=true -Dtest.filter=atomic -Dtest.servers=4 -Dtest.requests=100 -Dtest.threads=2 -Dtest.failover-ratio=0.1 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.204408329S
	Session: 9B8E81803F74BFEE6D63CDE9EB07C671
		Recorded request IDs: [0, 2, 1, 4, 3, 5, 6, 8, 7, 9, 10, 12, 11, 13, 14, 15, 16, 18, 17, 20, 19, 21, 22, 23, 24, 25, 25, 27, 26, 29, 28, 31, 30, 32, 33, 35, 34, 36, 36, 37, 37, 38, 39, 40, 41, 43, 42, 45, 44, 47, 46, 48, 49, 51, 50, 53, 52, 54, 55, 57, 56, 59, 58, 61, 60, 63, 62, 64, 65, 66, 67, 69, 68, 70, 71, 73, 72, 74, 75, 76, 76, 78, 77, 80, 79, 82, 81, 84, 83, 86, 85, 87, 88, 89, 90, 91, 91, 92, 93, 94]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 36, 37, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64, 65, 66, 67, 68, 69, 70, 71, 72, 73, 74, 75, 76, 76, 77, 78, 79, 80, 81, 82, 83, 84, 85, 86, 87, 88, 89, 90, 91, 91, 92, 93, 94]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64, 65, 66, 67, 68, 69, 70, 71, 72, 73, 74, 75, 76, 77, 78, 79, 80, 81, 82, 83, 84, 85, 86, 87, 88, 89, 90, 91, 92, 93, 94, 95, 96, 97, 98, 99]
	Last request ID:
		server-1: 94
		server-2: 94
		server-3: 94
		server-4: 94
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.204408329S
Lost sessions:
	0
Stale reads (out of 100):
	5
Lost writes (out of 100): server-1
	0
Lost writes (out of 100): server-2
	0
Lost writes (out of 100): server-3
	0
Lost writes (out of 100): server-4
	0
****************************************************************
```

WildFly:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=wildfly -Dtest.filter=atomic -Dtest.servers=4 -Dtest.requests=100 -Dtest.threads=2 -Dtest.failover-ratio=0.1 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.734159022S
	Session: NTfltMnJ-BEDAjv7YwF5rSgpMRc2WAB3dOG6gYOl
		Recorded request IDs: [0, 1, 2, 4, 3, 5, 6, 7, 8, 10, 9, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 39, 38, 40, 41, 43, 42, 45, 44, 46, 47, 49, 48, 50, 51, 52, 53, 54, 55, 56, 57, 59, 58, 60, 61, 63, 62, 64, 65, 67, 66, 68, 69, 70, 71, 72, 74, 73, 75, 76, 77, 78, 80, 79, 81, 82, 83, 84, 85, 86, 87, 88, 89, 90, 92, 91, 93, 94, 95, 96, 97, 98, 99]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64, 65, 66, 67, 68, 69, 70, 71, 72, 73, 74, 75, 76, 77, 78, 79, 80, 81, 82, 83, 84, 85, 86, 87, 88, 89, 90, 91, 92, 93, 94, 95, 96, 97, 98, 99]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64, 65, 66, 67, 68, 69, 70, 71, 72, 73, 74, 75, 76, 77, 78, 79, 80, 81, 82, 83, 84, 85, 86, 87, 88, 89, 90, 91, 92, 93, 94, 95, 96, 97, 98, 99]
	Last request ID:
		server-1: 99
		server-2: 99
		server-3: 99
		server-4: 99
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.734159022S
Lost sessions:
	0
Stale reads (out of 100):
	0
Lost writes (out of 100): server-1
	0
Lost writes (out of 100): server-2
	0
Lost writes (out of 100): server-3
	0
Lost writes (out of 100): server-4
	0
****************************************************************
```

When requests have a 10% chance of being forwarded to a different server, we finally see variations in the capabilities of our distributed containers.

In OpenLiberty, Payara, and Tomcat, approximately 5-10% of requests read stale request identifiers from the session, which is roughly proportional to our failover ratio.
There are a few possible reasons for this...

### Lack of concurrency controls on failover

In the previous execution, we used 2 threads per client.
Consider the following sequence of events of 2 concurrent request threads (for the same session) forwarded to a new failover target:

```mermaid
sequenceDiagram
	Thread1 ->>+ SessionManager: Find session
	Thread2 ->>+ SessionManager: Find session
	SessionManager ->>+ SharedPersistence: Load session
	SessionManager ->>+ SharedPersistence: Load session
	SharedPersistence ->>- SessionManager: Deserialise session
	SharedPersistence ->>- SessionManager: Deserialise session
	SessionManager ->>- Thread1: return session
	SessionManager ->>- Thread2: return session (copy)
```

In the event that the load balancer selects a new server target for 2 concurrent requests, these requests can arrive on a server whose session state is serialised.
If both threads are allowed to deserialise that state, each thread will now operate with separate object instances of the same session attribute.
Even though our session attribute is an AtomicInteger, each request thread will end up reading and incrementing separate AtomicInteger instances.
This is reflected in the report as a stale read.

### Specification violation

Consider the following sequence of events of 2 concurrent request threads for the same session, where one is forwarded to the server for which the session has affinity, while the other is directed to a new failover target:

```mermaid
sequenceDiagram
    Actor Client
    Actor Admin
    Client ->>+ Gateway: Request with affinity for Server1
	Gateway ->>+ Server1: Forward request
	Admin ->> Server1: Initiate shutdown
	Server1 ->> Server1: Read session
	Server1 ->> Server1: Modify session
    Client ->>+ Gateway: Request with affinity for Server1
	Gateway ->>+ Server1: Forward request
	Server1 ->>- Gateway: 503 response
	Gateway ->>+ Server2: Failover
	Server2 ->> Server2: Read session (dirty)
    Server1 ->> Server1: Persist/Replicate session (will be lost)
    Server1 ->>- Gateway: response
    Gateway ->>- Client: response
    Server2 ->> Server2: Update session
    Server2 ->> Server2: Persist/Replicate session (overwrite)
    Server2 ->>- Gateway: response
    Gateway ->>- Client: response
```

In the event that a request is concurrent with a failover request, without cluster-wide concurrency controls, each server will permit reads/writes for the same session.
This can result in a dirty read or lost write.

As you might recall from previous sections, [&sect;7.7.2 of the Jakarta Servlet specification](https://jakarta.ee/specifications/servlet/6.1/jakarta-servlet-spec-6.1.html#distributed-environments) begins with this requirement for distributed containers:

> Within an application marked as distributable, all requests that are part of a session must be handled by one JVM at a time.

Any distributed container that does not enforce this will interfere with per-JVM application concurrency controls, and therefore violate the servlet specification.

Notably, WildFly actually *does* enforce this requirement by default, and thus is able to handle failover requests without dirty reads or lost writes.

## Imagine there's no affinity...

While proposing a fix to Spring Session that was causing duplicate invocations of SessionRepository.save(...) per request, I referenced the above requirement from the servlet specification to justify the necessity of a well-defined session lifecycle, and was given a [rather perplexing response](https://github.com/spring-projects/spring-session/pull/1732#issuecomment-739047895):

> I'm afraid the excerpt you're quoting isn't really applicable to modern environments, as nowadays we typically have round robin based load-balancers that distribute requests evenly between the nodes in a cluster.
> Spring Session is exactly here to address that scenario so that users don't have to resort to anti-patterns like sticky sessions (which is something Servlet spec seems to suggest there).

:tada: Apparently, session affinity is a relic of the past!
"Modern" applications with sessions can use load balancing without the need for session affinity!

Great! Let's simulate a reverse proxy using random balancing (without session affinity) using our companion project by setting the failover-ratio to 100%.

Before testing with any concurrency, let's verify that each container can at least handle a single client making sequential requests to a cluster of 4 servers using a failover-ratio of 100%.
Even though each subsequent request is handled by a different server, no server will actually access the same session at the same time.

OpenLiberty:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=openliberty -Dtest.container.compliance=true -Dtest.filter=atomic -Dtest.servers=4 -Dtest.clients=1 -Dtest.requests=100 -Dtest.threads=1 -Dtest.failover-ratio=1.0
```

```
****************************************************************
Execution time:
	PT0.835610725S
Lost sessions:
	0
Stale reads (out of 100):
	79
Lost writes (out of 100): server-1
	1
Lost writes (out of 100): server-2
	1
Lost writes (out of 100): server-3
	1
Lost writes (out of 100): server-4
	1
****************************************************************
```

Payara Micro:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=payara -Dtest.filter=atomic -Dtest.workarounds=true -Dtest.servers=4 -Dtest.clients=1 -Dtest.requests=100 -Dtest.threads=1 -Dtest.failover-ratio=1.0
```

```
Execution time:
	PT0.776077047S
Lost sessions:
	0
Stale reads (out of 100):
	0
Lost writes (out of 100): server-1
	0
Lost writes (out of 100): server-2
	0
Lost writes (out of 100): server-3
	0
Lost writes (out of 100): server-4
	0
****************************************************************
```

Tomcat:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=tomcat -Dtest.filter=atomic -Dtest.workarounds=true -Dtest.servers=4 -Dtest.clients=1 -Dtest.requests=100 -Dtest.threads=1 -Dtest.failover-ratio=1.0
```

```
****************************************************************
Execution time:
	PT0.360227443S
Lost sessions:
	0
Stale reads (out of 100):
	0
Lost writes (out of 100): server-1
	4
Lost writes (out of 100): server-2
	4
Lost writes (out of 100): server-3
	4
Lost writes (out of 100): server-4
	4
****************************************************************
```

WildFly:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=wildfly -Dtest.filter=atomic -Dtest.servers=4 -Dtest.clients=1 -Dtest.requests=100 -Dtest.threads=1 -Dtest.failover-ratio=1.0
```

```
****************************************************************
Execution time:
	PT0.993203382S
Lost sessions:
	0
Stale reads (out of 100):
	0
Lost writes (out of 100): server-1
	0
Lost writes (out of 100): server-2
	0
Lost writes (out of 100): server-3
	0
Lost writes (out of 100): server-4
	0
****************************************************************
```

Right out of the gate, we are off to a rocky start...

Remember that the number of stale reads is computed by counting the number of duplicate request identifiers recorded per response, implying that one or more requests read an outdated value and thus generated the same request identifier as a previous request.
The number of lost writes per server is computed by subtracting the number of stale reads from the difference between the last request identifier per server and the expected value, and thus represents an update whose loss was not due to a stale read.

Both Payara and WildFly were able to process all sequential requests successfully without any stale reads nor failures of any kind.

Even a "traditional" web page (i.e. one that does not use the ECMAScript fetch API) likely contains multiple refe
Tomcat, on the other hand, behaves very strangely.
The first time a server receives a request for the existing session, it fails to locate the session attribute containing the request identifier.
Logically, this should never occur, since this attribute was created during the session creation event.

OpenLiberty exhibits an alarming number of stale reads and lost writes, especially given that all requests were made sequentially.
This implies that sessions replicate after the response is flushed, but that subsequent requests routed to a different server do not wait for the previous replication to complete, and instead are permitted to read outdated session attributes.

Remember that this run used *sequential* requests, whereas "modern" web applications usually involve some level of request concurrency per-user.
Even a "traditional" web page (i.e. one that does not use the ECMAScript fetch API) likely contains multiple references to user-specific assets, e.g. scripts, stylesheets, images, frames, etc, requiring a series of concurrent requests for the same session, even if those request are not likely to modify the session.

We can observe how these containers would handle a "modern" web application without relying on session affinity by re-running our test harness using a failover-ratio of 100%, but with an increasing number of threads per run.
By using `test.threads=2`, the probability of multi-server request concurrency (for the same session) is 75%.
When `test.threads=4`, the probability of multi-server request concurrency is ~98%, while the probability of full-cluster concurrency (where concurrent requests for a given session route to every server) is ~9%.
When `test.threads=8`, the probability of multi-server request concurrency is near certain, while the probability of full-cluster concurrency is ~62%.

For the purposes of brevity and for ease of comparison, I have converted the significant figures from the reports to a graph, and for smoother results, have increased the number of requests to 1000:

```mermaid
xychart
	title "Random routing: Stale Reads"
	x-axis "Concurrency (number of threads)" [1, 2, 3, 4, 5, 6, 7, 8]
	y-axis "Stale reads (out of 1000)" 0 --> 1000
	line "OpenLiberty" [769, 783, 779, 815, 825, 851, 884, 855]
	line "Payara" [0, 412, 563, 617, 665, 625, 652, 647]
	line "Tomcat" [0, 361, 512, 578, 597, 639, 694, 687]
	line "WildFly" [0, 0, 0, 0, 0, 0, 0, 0]
```

```mermaid
xychart
	title "Random routing: Lost writes"
	x-axis "Concurrency (number of threads)" [1, 2, 3, 4, 5, 6, 7, 8]
	y-axis "Average lost writes per server (out of 1000)" 0 --> 20
	line "OpenLiberty" [1, 1, 2, 1, 3, 2, 3, 1]
	line "Payara" [0, 0, 0.75, 0.5, 0.75, 2.5, 0, 2.5]
	line "Tomcat" [3, 4, 2, 13.25, 4.5, 4.75, 5, 19.5]
	line "WildFly" [0, 0, 0, 0, 0, 0, 0, 0]
```

```mermaid
xychart
	title "Random routing: Request failures"
	x-axis "Concurrency (number of threads)" [1, 2, 3, 4, 5, 6, 7, 8]
	y-axis "Request failures (out of 1000)" 0 --> 20
	line "OpenLiberty" [0, 0, 0, 0, 0, 0, 0, 0]
	line "Payara" [0, 0, 0, 0, 0, 0, 0, 0]
	line "Tomcat" [3, 4, 2, 11, 4, 4, 5, 19]
	line "WildFly" [0, 0, 0, 0, 0, 0, 0, 0]
```

```mermaid
xychart
	title "Random routing: Total execution time"
	x-axis "Concurrency (number of threads)" [1, 2, 3, 4, 5, 6, 7, 8]
	y-axis "Total execution time for 1000 requests (seconds)" 0.0 --> 5.0
	line "OpenLiberty" [4.504844021, 2.388783785, 1.8412225, 1.812423793, 2.075753635, 2.081765502, 1.97315379, 1.866892505]
	line "Payara" [4.619316823, 2.304253834, 1.579736359, 1.297087708, 1.195209388, 1.074730996, 1.052909451, 1.003635071]
	line "Tomcat" [1.42005799, 1.0153135, 0.761602291, 0.663374225, 0.577829258, 0.594259648, 0.535126134, 0.580316035]
	line "WildFly" [4.214738065, 3.679710116, 3.048063493, 2.737586177, 2.37147127, 2.204575753, 2.038067884, 1.882630308]
```

What can we conclude?

For OpenLiberty, Payara, and Tomcat, at least, session affinity is *absolutely* required in order to retain session consistency between requests.
These containers do not appear to make any attempt to coordinate reads/writes for the same session across multiple JVMs.
In the event that a request is handled by a different server than the one to which the session has affinity, there is a high probably that the session state will not be consistent with previous requests.

**Of the four containers tested, WildFly is the only application server able to maintain *flawless* session consistency, even when multiple concurrent requests are handled by multiple servers simultaneously.**.

In a later section, I will explain how we achieve this, at what cost, and why you should still use session affinity with a WildFly cluster.

But lest we forget, as our friend mentioned above, Spring Session was created to solve this very problem!
If we instrument our application to use Spring Session, we can still deploy applications to any container without the encumbrance of session affinity; or so goes the claim...

Using our companion project, we can use the same test scenario from above, but with the application configured to use Spring Session in place of the native container session management, using one of several distributed session repository implementations.
For this run, let's deploy to Tomcat:

Spring Session with Hazelcast:

```bash
$ ./mvnw verify -pl servlet -Dtest.spring=hazelcast -Dtest.container=tomcat -Dtest.workarounds=true -Dtest.filter=atomic -Dtest.servers=4 -Dtest.clients=1 -Dtest.requests=100 -Dtest.threads=1 -Dtest.failover-ratio=1.0 -Dtest.verbose=true
```

Spring Session with Infinispan (embedded):

```bash
$ ./mvnw verify -pl servlet -Dtest.spring=infinispan/embedded -Dtest.container=tomcat -Dtest.workarounds=true -Dtest.filter=atomic -Dtest.servers=4 -Dtest.clients=1 -Dtest.requests=100 -Dtest.threads=1 -Dtest.failover-ratio=1.0 -Dtest.verbose=true
```

Spring Session with Infinispan (remote):

```bash
$ ./mvnw verify -pl servlet -Dtest.spring=infinispan/remote -Dtest.container=tomcat -Dtest.workarounds=true -Dtest.filter=atomic -Dtest.servers=4 -Dtest.clients=1 -Dtest.requests=100 -Dtest.threads=1 -Dtest.failover-ratio=1.0 -Dtest.verbose=true
```

Spring Session with Redis:

```bash
$ ./mvnw verify -pl servlet -Dtest.spring=redis -Dtest.container=tomcat -Dtest.workarounds=true -Dtest.filter=atomic -Dtest.servers=4 -Dtest.clients=1 -Dtest.requests=100 -Dtest.threads=1 -Dtest.failover-ratio=1.0 -Dtest.verbose=true
```

```mermaid
xychart
	title "Random routing: Spring Session: Stale reads"
	x-axis "Concurrency (number of threads)" [1, 2, 3, 4, 5, 6, 7, 8]
	y-axis "Stale reads (out of 1000)" 0 --> 1000
	line "Hazelcast" [0, 464, 601, 686, 703, 690, 716, 715]
	line "Infinispan (embedded)" [0, 335, 509, 653, 722, 781, 822, 830]
	line "Infinispan (remote)" [0, 458, 534, 613, 664, 729, 778, 803]
	line "Redis" [0, 435, 649, 723, 747, 782, 779, 790]
```

```mermaid
xychart
	title "Random routing: Spring Session: Lost writes"
	x-axis "Concurrency (number of threads)" [1, 2, 3, 4, 5, 6, 7, 8]
	y-axis "Average lost writes per server (out of 1000)" 0 --> 10
	line "Hazelcast" [0, 0, 0, 0, 0, 0, 0, 0]
	line "Infinispan (embedded)" [0, 0, 0, 0, 1, 0, 0, 4]
	line "Infinispan (remote)" [0, 0, 0, 0, 1, 2, 2, 0]
	line "Redis" [0, 0, 0, 0, 0, 0, 0, 0]
```

```mermaid
xychart
	title "Random routing: Spring Session: Total execution time"
	x-axis "Concurrency (number of threads)" [1, 2, 3, 4, 5, 6, 7, 8]
	y-axis "Total execution time for 1000 requests (seconds)" 0.0 --> 5.0
	line "Hazelcast" [2.377838465, 1.550241808, 1.109701006, 1.032275403, 0.949166146, 0.872780781, 0.896032835, 0.914684227]
	line "Infinispan embedded" [3.859016694, 2.298066874, 2.057063352, 1.952724814, 1.946758715, 1.946275088, 1.968725428, 1.950759248]
	line "Infinispan remote" [2.587820808, 1.551871974, 1.212157764, 1.132473385, 1.16108178, 1.280921373, 1.351123767, 1.286628694]
	line "Redis" [3.429815049, 2.303379407,1.895399564, 1.70122562, 1.401050277, 1.334841863, 1.316801002, 1.350150117]
```

That is not quite what we were promised.

Plainly, Spring Session no more capable of maintaining session consistency in the absence of session affinity than proper servlet containers.

On a positive note, even with 8 concurrent requests to the cluster, unlike Tomcat's native distributed manager, no session repository caused any request failures, and the number of lost writes is relatively low.
This is likely a side-effect of replication being triggered earlier in the request chain, i.e. within a servlet filter, relative to when the response is flushed.
However, all session repository implementations suffer from the same issue as OpenLiberty, Payara, and Tomcat: multiple concurrent requests cannot safely read/write from/to the session from different cluster members.
Each of these containers permits concurrent access to the same logical session from multiple JVMs, in violation of the explicit requirement from the servlet specification.

In a future section, we will explore Spring Session in more detail, and what application developers should know before committing to the Spring ecosystem.

*Paul Ferraro*<br>*Software Developer, IBM*<br/>*Clustering lead for WildFly and JBoss Enterprise Application Platform*

[&laquo; Part III: Session Attribute Mutability](mutability.md) | Next &raquo;

