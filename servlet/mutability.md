# Distributed Web Applications, Redux, Part III

In the [previous section](concurrency.md), we explored how the [Jakarta Servlet specification](https://jakarta.ee/specifications/servlet/6.1/jakarta-servlet-spec-6.1.html) defines a distributable web application:

> A web application that is written so that it can be deployed in a web container distributed across multiple Java virtual machines running on the same host or different hosts.

What does it mean to be "written so that [an application] can be deployed in a web container distributed across multiple JVMs"?

According to the specification, the requirements for an application developer writing a distributable web application are simple:

* The `/WEB-INF/web.xml` deployment descriptor must include the `<distributable/>` element.
* Session attributes must be `Serializable`, although containers may provide additional mechanisms.
* The application must ensure thread safe access to the attribute objects themselves.

From the perspective of a distributed web container, the requirements are more elaborate:

* All requests that are part of a session must be handled by one JVM at a time.
* The container must ensure that manipulation of internal distributed data structures representing the session attributes is performed in a thread safe manner.
* The container must accept session attribute objects that implement the Serializable interface.
* Migration of sessions will be handled by container-specific facilities.

Provided that both the application and container meet these requirements, the specification promises:

> These restrictions mean that the Application Developer is ensured that there are no additional concurrency issues beyond those encountered in a non-distributed container.

Last time, we evaluated and tested a servlet filter produced by a free-tier LLM that tracks unique request identifiers within the HttpSession.
The initial proposal had rather obvious concurrency issues, which we gradually tuned, until arriving at a final implementation that was both thread-safe and portable.

We also leveraged a [companion project](README.md) to run local simulations of the various filter implementations on a number of servlet containers.

## Mutable session attributes

If, instead of using a free-tier LLM, had we prompted a more sophisticated coding agent, it would have generated code like the following:

```java
/**
 * Servlet filter that encapsulates tracking of unique request identifier per application user.
 * @author Elias Thorne
 */
@WebFilter(urlPatterns = { "/*" })
public class RequestIdentifierFilter extends HttpFilter {
	public static final String REQUEST_ID_KEY = "x-request-id";
	public static final Integer INITIAL_REQUEST_ID = 0;

	@WebListener
	public static class RequestIdentifierListener implements HttpSessionListener {
		@Override
		public void sessionCreated(HttpSessionEvent event) {
			HttpSession session = event.getSession();
			session.setAttribute(REQUEST_ID_KEY, new AtomicInteger(INITIAL_REQUEST_ID));
		}
	}

	@Override
	protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws IOException, ServletException {
		HttpSession session = request.getSession(false);
		Integer requestId = (session != null) ? this.getRequestId(session) : INITIAL_REQUEST_ID;
		request.setAttribute(REQUEST_ID_KEY, requestId);
		// Record to response header for testing
		response.setIntHeader(REQUEST_ID_KEY, requestId);
		chain.doFilter(request, response);
	}

	private Integer getRequestId(HttpSession session) {
		AtomicInteger requestId = (AtomicInteger) session.getAttribute(REQUEST_ID_KEY);
		return requestId.incrementAndGet();
	}
}
```

The filter implementation produced is roughly similar, but now uses an AtomicInteger to track the request identifier.
The new filter implementation is notably free of thread synchronisation, and instead achieves atomic incrementation by leveraging the compare-and-swap behaviour of `AtomicInteger`.

We can use our companion project to validate the thread-safety of this new implementation against a single server:

OpenLiberty:

```bash
$ mvn verify -pl servlet -Dtest.container=openliberty -Dtest.filter=atomic -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.090312972S
	Session: CfuB7h12xWP6oG08ZEObCS-
		Recorded request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.090312972S
Lost sessions:
	0
Stale reads (out of 20):
	0
****************************************************************
```

Payara Micro:

```bash
$ mvn verify -pl servlet -Dtest.container=payara -Dtest.filter=atomic -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.129656295S
	Session: dab346c489751b46c9537f9c0032
		Recorded request IDs: [0, 2, 1, 3, 4, 5, 6, 7, 8, 9, 10, 12, 11, 13, 14, 16, 15, 18, 17, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.129656295S
Lost sessions:
	0
Stale reads (out of 20):
	0
****************************************************************
```

Tomcat:

```bash
$ mvn verify -pl servlet -Dtest.container=tomcat -Dtest.filter=atomic -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.065456741S
	Session: 703301F7E55FA050C6042FB044C8641D
		Recorded request IDs: [0, 2, 1, 3, 4, 6, 5, 8, 7, 9, 10, 12, 11, 13, 14, 15, 16, 17, 18, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.065456741S
Lost sessions:
	0
Stale reads (out of 20):
	0
****************************************************************
```

WildFly:

```bash
$ mvn verify -pl servlet -Dtest.container=wildfly -Dtest.filter=atomic -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.098250606S
	Session: zKSVpqXPLHPxWGjv_5VnzajsnP_CtVtEIdYWlG_S
		Recorded request IDs: [0, 1, 2, 4, 3, 5, 6, 7, 8, 10, 9, 11, 12, 13, 14, 16, 15, 18, 17, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.098250606S
Lost sessions:
	0
Stale reads (out of 20):
	0
****************************************************************
```

So far, so good.

Let's now validate the same filter against each container, but now deployed to a cluster of 3 servers:

OpenLiberty (using Hazelcast):

```bash
$ mvn verify -pl servlet -Dtest.container=openliberty -Dtest.filter=atomic -Dtest.servers=3 -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.12384753S
	Session: 8J5wuXrTrdLJatHufA0CFKe
		Recorded request IDs: [0, 1, 2, 3, 4, 6, 5, 7, 8, 10, 9, 12, 11, 13, 14, 15, 16, 18, 17, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Last request ID:
		server-1: 19
		server-2: 0
		server-3: 0
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.12384753S
Lost sessions:
	0
Stale reads (out of 20):
	0
Lost writes (out of 20): server-1
	0
Lost writes (out of 20): server-2
	19
Lost writes (out of 20): server-3
	19
****************************************************************
```

Payara Micro (using Hazelcast and with workarounds enabled):

```bash
$ mvn verify -pl servlet -Dtest.container=payara -Dtest.workarounds=true -Dtest.filter=atomic -Dtest.servers=3 -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.138729315S
	Session: 751c3ff2cc0a48db91da22546913
		Recorded request IDs: [0, 2, 1, 4, 3, 6, 5, 7, 8, 10, 9, 11, 12, 13, 14, 16, 15, 17, 18, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Last request ID:
		server-1: 19
		server-2: 19
		server-3: 19
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.138729315S
Lost sessions:
	0
Stale reads (out of 20):
	0
Lost writes (out of 20): server-1
	0
Lost writes (out of 20): server-2
	0
Lost writes (out of 20): server-3
	0
****************************************************************
```

Tomcat (using DeltaManager/Tribes):

```bash
$ mvn verify -pl servlet -Dtest.container=tomcat -Dtest.filter=atomic -Dtest.servers=3 -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.076738474S
	Session: 7851105CC0C5CFF35B838B90999BC2ED
		Recorded request IDs: [0, 2, 1, 3, 4, 6, 5, 7, 8, 9, 10, 11, 12, 13, 14, 16, 15, 17, 18, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Last request ID:
		server-1: 19
		server-2: 0
		server-3: 0
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.076738474S
Lost sessions:
	0
Stale reads (out of 20):
	0
Lost writes (out of 20): server-1
	0
Lost writes (out of 20): server-2
	19
Lost writes (out of 20): server-3
	19
****************************************************************
```

WildFly:

```bash
$ mvn verify -pl servlet -Dtest.container=wildfly -Dtest.filter=atomic -Dtest.servers=3 -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.168153269S
	Session: X6K0w3jp2HlHAytJ9XV8sSvegXp3sGoo48wq7xC6
		Recorded request IDs: [0, 1, 2, 3, 4, 5, 6, 8, 7, 10, 9, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Last request ID:
		server-1: 19
		server-2: 19
		server-3: 19
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.168153269S
Lost sessions:
	0
Stale reads (out of 20):
	0
Lost writes (out of 20): server-1
	0
Lost writes (out of 20): server-2
	0
Lost writes (out of 20): server-3
	0
****************************************************************
```

What is going on here?

The reports for WildFly and Payara match our expectations, however, the reports from OpenLiberty and Tomcat do not.
When deploying to these containers, while verifying request identifiers on server-2 and server-3, the requested session is found, but the session attribute containing the request identifier still contains its initial value.

### Issue #1: Immutability assumptions

While the filter implementation above complies with the application requirements established by the servlet specification, the distributed session manager implementations in OpenLiberty and Tomcat impose additional requirements.
In particular, the default configurations of these containers presume that all session attributes are immutable, an assumption with no basis in the specification.
According to the documentation for these containers, modifications to a mutable session attribute requires that the application calls `HttpSession.setAttribute(...)` using the same object reference.

```java
AtomicInteger foo = (AtomicInteger) session.getAttribute("foo");
foo.incrementAndGet();
session.setAttribute("foo", foo);
```

Without this, OpenLiberty and Tomcat do not detect that the mutable session attribute was modified and thus requires replication/persistence, which is why, in the test runs above, server-2 and server-3 still hold to the value of the original `HttpSession.setAttribute(...)`.

Unfortunately, because the distributed session manager of the former Jakarta Servlet reference implementation makes this assumption, many developers assume that such behaviour is universal.
As demonstrated above, that assumption is false.

Similarly, there seems to be a widely held belief that invoking `HttpSession.setAttribute(...)` following modification of a mutable session attribute is necessary for portability, rather than just a heavy-handed optimisation; and that doing this within a container that does not otherwise require it is *harmless*.

As the author of WildFly's distributed session managers, i.e. one of the application servers that does not require this workaround, I have always found this problematic.

At first glance, the code above appears to imply that the HttpSession uses *traditional* call-by-value semantics.
Of course, in Java, all method invocations use call-by-value, but rather than using a copy of a pointer, I mean that a subsequent retrieval of the same attribute will return a different object reference.

Consider a hypothetical distributable session manager that actually uses traditional call-by-value semantics, where session attributes are stored with a `Map<String, byte[]>`.
Meaning, `setAttribute(String, Object)` stores the attribute name into the map using the serialised object, and `getAttribute(String)` returns the deserialised object for a given name.

```java
Foo foo1 = (Foo) session.getAttribute("foo");
Foo foo2 = (Foo) session.getAttribute("foo");
assert foo1 != foo2;
```

In such an implementation, session attribute modifications performed via object mutation are only visible to the current request thread, and only become visible to subsequent requests (or other requests threads) after calling `HttpSession.setAttribute(String, Object)`.

What are the implications of this?

Recall that [&sect;7.7.2 of the Jakarta Servlet specification](https://jakarta.ee/specifications/servlet/6.1/jakarta-servlet-spec-6.1.html#distributed-environments) describes requirements of the container with the following purpose:

> ... the Application Developer is ensured that there are no additional concurrency issues beyond those encountered in a non-distributed container.

In a non-distributed container, multiple threads can safely read and mutate thread-safe session attributes.
However, in our hypothetical session manager that uses traditional call-by-value semantics, each thread will read an independently deserialised copy of the session attribute value, and multiple threads will otherwise overwrite each other's updates!

Therefore, a distributed session manager implemented with traditional call-by-value semantics *cannot* comply with the specification since the same code would have different threading semantics depending on whether or not the application is distributable.

Secondly, requiring `HttpSession.setAttribute(...)` for a mutated attribute introduces logical ambiguity.
Does this seemingly redundant operation indicate *that* a session attribute was modified? or *when* a session attribute was modified?
Consider the following:

```java
AtomicInteger foo = (AtomicInteger) session.getAttribute("foo");
foo.incrementAndGet();
session.setAttribute("foo", foo);
foo.incrementAndGet();
session.setAttribute("foo", foo);
```

If the first call to `setAttribute(...)` was sufficient to indicate that the attribute was updated, then the second call would serve no purpose.
Thus the following code is logically equivalent to the code above:

```java
AtomicInteger foo = (AtomicInteger) session.getAttribute("foo");
session.setAttribute("foo", foo);
foo.incrementAndGet();
foo.incrementAndGet();
```

Blech.

Lastly, and most significantly, requiring a call to `HttpSession.setAttribute(...)` following mutation of a session attribute can alter the order in which multiple threads would have otherwise modified an attribute, unless we introduce additional concurrency controls.
Consider the following sequence of two threads that read from and write to the same attribute of a non-distributable session within the same JVM:

```mermaid
sequenceDiagram
	Thread1 ->> HttpSession: AtomicBoolean foo = (AtomicBoolean) session.getAttribute("foo");
	Thread2 ->> HttpSession: AtomicBoolean foo = new AtomicBoolean(false);
	Thread1 ->> Thread1: foo.set(true);
	Thread2 ->> HttpSession: session.setAttribute("foo", foo);
```

After this sequence of events, subsequent calls to `session.getAttribute("foo")` (from any thread) will return `false`, the value asserted by Thread2.

Now consider the same sequence of operations, but run within a distributed web application deployed to OpenLiberty or Tomcat, where Thread1 needs to invoke `session.setAttribute(...)` following modification of its mutable session attribute:

```mermaid
sequenceDiagram
	Thread1 ->> HttpSession: AtomicBoolean foo = (AtomicBoolean) session.getAttribute("foo");
	Thread2 ->> HttpSession: AtomicBoolean foo = new AtomicBoolean(false);
	Thread1 ->> Thread1: foo.set(true);
	Thread2 ->> HttpSession: session.setAttribute("foo", foo);
	Thread1 ->> HttpSession: session.setAttribute("foo", foo);
```

Because Thread1 needed to re-assert its attribute reference, we have inadvertently overwritten the value previously asserted by Thread2, even though Thread1's modification otherwise would have happened before Thread2's.
Subsequent calls to `session.getAttribute("foo")` (from any thread) will now return `true`, where they previously returned `false`.

While the implications of this are subtle, correcting this behaviour would involve the addition of concurrency controls that would otherwise have not been necessary.
I would certainly classify this as "additional concurrency issues beyond those encountered in a non-distributed container", and thus a violation of the servlet specification.

> [!NOTE]
> When using Payara, keep in mind that, while its default session `persistenceScope`, i.e. `session`, handles mutable session attributes without resorting to workarounds, other `persistenceScope` values, e.g. `modified-session`, `modified-attribute`, do not.
> You can experiment with this using the companion project by changing persistence scopes in Payara via the `test.container.payara.persistence-scope` system property.

For OpenLiberty, we can modify its default configuration to remove this immutability assumption by setting the `writeContents` attribute within the `httpSession` configuration within `server.xml` to `GET_AND_SET_ATTRIBUTES`.
The companion project can be configured to apply this automatically via the `test.container.compliance=true` system property.

Unfortunately, none of Tomcat's clustered session manager implementations expose any such configuration, applications must either modify their application to perform an extra call to `HttpSession.setAttribute(...)` following mutable session modification, or implement a custom valve/filter that does this for every request.

In contrast, WildFly treats all session attributes as mutable, unless the attribute value is of a known immutable JDK type (e.g. boxed numbers, unmodifiable collections, etc.) or was otherwise specified to be immutable, e.g. via deployment descriptor or annotation.
Consequently, WildFly retains consistent semantics between distributable and non-distributable web applications, regardless of the granularity with which sessions are replicated/persisted.

We can modify the filter above to accommodate Tomcat's session attribute immutability assumption:

```java
@WebFilter(urlPatterns = { "/*" })
public class RequestIdentifierFilter extends HttpFilter {
	public static final String REQUEST_ID_KEY = "x-request-id";
	public static final Integer INITIAL_REQUEST_ID = 0;
	private static final boolean WORKAROUNDS = Boolean.getBoolean("test.workarounds");

	@WebListener
	public static class Listener implements HttpSessionListener {
		@Override
		public void sessionCreated(HttpSessionEvent event) {
			HttpSession session = event.getSession();
			session.setAttribute(REQUEST_ID_KEY, new AtomicInteger(INITIAL_REQUEST_ID));
		}
	}

	@Override
	protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws IOException, ServletException {
		HttpSession session = request.getSession(false);
		Integer requestId = (session != null) ? this.getRequestId(session) : INITIAL_REQUEST_ID;
		request.setAttribute(REQUEST_ID_KEY, requestId);
		// Record to response header for testing
		response.setIntHeader(REQUEST_ID_KEY, requestId);
		chain.doFilter(request, response);
	}

	private Integer getRequestId(HttpSession session) {
		AtomicInteger requestId = (AtomicInteger) session.getAttribute(REQUEST_ID_KEY);
		Integer currentRequestId = requestId.incrementAndGet();
		if (WORKAROUNDS) {
			session.setAttribute(REQUEST_ID_KEY, requestId);
		}
		return currentRequestId;
	}
}
```

With this workaround in place, we can validate behaviour of our filter in a cluster of 3 servers on OpenLiberty and Tomcat:

OpenLiberty (using modified configuration):

```bash
$ mvn verify -pl servlet -Dtest.container=openliberty -Dtest.container.compliance=true -Dtest.filter=atomic -Dtest.servers=3 -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.116318533S
	Session: mBZmGdsSZIxqLoi_BGsv223
		Recorded request IDs: [0, 1, 2, 4, 3, 5, 6, 7, 8, 9, 10, 11, 12, 14, 13, 16, 15, 18, 17, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.116318533S
Lost sessions:
	0
Stale reads (out of 20):
	0
****************************************************************
```

Tomcat (using code workaround):

```shell
$ mvn verify -pl servlet -Dtest.container=tomcat -Dtest.workarounds=true -Dtest.filter=atomic -Dtest.servers=3 -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.092047424S
	Session: 7ED6C3D73E6C139E6C869C5730E91BCC
		Recorded request IDs: [0, 2, 1, 4, 3, 6, 5, 7, 8, 9, 10, 12, 11, 14, 13, 16, 15, 18, 17, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.092047424S
Lost sessions:
	0
Stale reads (out of 20):
	0
****************************************************************
```

## Session Affinity and Failover

So far, we have validated our thread-safe servlet filter against a cluster of servers using an access pattern that emulates ideal conditions: directing all requests for a given session to the same server instance.
We did perform requests to other servers, but these were read-only, and were not performed until after all other requests performing session updates had already completed.

In the next section we will dive deeper into session affinity and observe how different containers behave when conditions are less than ideal.

*Paul Ferraro*<br>*Software Developer, IBM*<br/>*Clustering lead for WildFly and JBoss Enterprise Application Platform*

[&laquo; Part II: Request Concurrency](concurrency.md) | [Part IV: Session Affinity &raquo;](affinity.md)

