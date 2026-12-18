# Distributed Web Applications, Redux: Part II

In the [previous section](specification.md), we explored how the [Jakarta Servlet specification](https://jakarta.ee/specifications/servlet/6.1/jakarta-servlet-spec-6.1.html) defines a distributable web application:

> A web application that is written so that it can be deployed in a web container distributed across multiple Java virtual machines running on the same host or different hosts.

In the next couple of sections, let's explore what it means for a web application to be "written so that it can be deployed in a web container distributed across multiple [JVMs]."

## HttpSession threading semantics

Before any discussion of distributed web applications can begin, we must first discuss non-distributed web applications.
After all, a web application that does not behave correctly when deployed to a single server will never behave correctly when deployed to multiple servers.

The HttpSession interface is over a quarter of a century old and the semantics for reading/writing state remain very primitive.
Session state is organised as a set of named attributes, analogous to a `java.util.Map<String, Object>`.
However, unlike `java.util.Map`, HttpSession methods are limited to either load or store, i.e. read or write.
For example, the insert/update and remove methods of the `java.util.Map` interface, i.e. `put(key, value)` and `remove(key)`, return the previous value mapped for the specified key, or null if no mapping existed.
However, the analogous `HttpSession.setAttribute(name, value)` and `HttpSession.removeAttribute(name)` methods do not return anything.
This means that even simple interactions with the HttpSession will often require multiple operations.

Essentially, while the HttpSession is a very simple interface, it is also easy to use incorrectly.

To demonstrate some common problematic usage of the HttpSession, consider the following hypothetical scenario:

Create a Jakarta Servlet filter that tracks unique request identifiers per application user for use by any servlet of an application:

* Request identifiers should take the form of a monotonically increasing integer.
* Requests with no associated session, or that establish a new session, should use an identifier of `0`.
* Request identifiers should be made available to servlets via a request attribute with the name: `x-request-id`.
* For verification purposes, request identifiers should be recorded into the HTTP header of each response, using the name `x-request-id`.
* The code must be portable to a wide array of servlet-based applications and servlet container implementations.

Supply this prompt to a recent version of a free-tier LLM and it will return an implementation that looks something like:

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
	public static class Listener implements HttpSessionListener {
		@Override
		public void sessionCreated(HttpSessionEvent event) {
			HttpSession session = event.getSession();
			session.setAttribute(REQUEST_ID_KEY, INITIAL_REQUEST_ID);
		}
	}

	@Override
	protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws IOException, ServletException {
		HttpSession session = request.getSession(false);
		Integer requestId = (session != null) ? this.getRequestId(session) : INITIAL_REQUEST_ID;
		// Make request ID available to servlet
		request.setAttribute(REQUEST_ID_KEY, requestId);
		// Record to response header for testing
		response.setIntHeader(REQUEST_ID_KEY, requestId);

		chain.doFilter(request, response);
	}

	private Integer getRequestId(HttpSession session) {
		Integer previousRequestId = (Integer) session.getAttribute(REQUEST_ID_KEY);
		Integer currentRequestId = previousRequestId + 1;
		session.setAttribute(REQUEST_ID_KEY, currentRequestId);
		return currentRequestId;
	}
}
```

The proposed filter implementation does the following:

* Prior to invoking any servlet, the current request identifier is determined and made available as a request attribute:
  * If the current request has no associated session, the current request identifier is assigned the value of `INITIAL_REQUEST_ID`
  * If the current request has an associated session, the previous request identifier is loaded from the HttpSession, incremented, and updated within the `HttpSession`.
* When a new session is created, the session is initialised with `INITIAL_REQUEST_ID`.

This filter implementation does appear, at least superficially, to meet the requirements, and is a close facsimile to how I might have implemented this 25 years ago, given the same prompt.
It does, however, have a major flaw.

Did you see the problem?

### Companion test harness

Before continuing, I strongly recommend downloading the companion project for this article, which will allow you to validate each scenario described here against a number of servlet containers and session managers so that you can observe the effects on session state correctness/consistency.

To get started, first clone the following repository:

```bash
$ git clone https://github.com/wildfly-clustering/wildfly-clustering-examples.git
$ cd wildfly-clustering-examples
```

You can validate the behaviour of the filter implementation using one of a number of servlet containers (in this case, using Tomcat) via the following command:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=tomcat -Dtest.filter=no-mutex -Dtest.clients=4 -Dtest.requests=20 -Dtest.verbose=true
```

This will launch a failsafe test that does the following:

* Starts a Tomcat instance using a container image, managed as an Arquillian remote container
* Creates a ShrinkWrap web application archive containing the filter implementation from above along with a simple servlet that:
  * Ensures an HttpSession exists
  * Records the current request ID to the response header
* Deploys the application archive to the Tomcat instance
* Performs invocations according to the test configuration
* Produces a report used to validate request identifiers produced by the filter

Ignoring the server logs, the above command should produce a report like the following:

```
****************************************************************
Client #1:
	Execution time: PT0.109564961S
	Session: FE0BC7299115DD514A14DEDC9ADE5A17
		Recorded request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
Client #2:
	Execution time: PT0.109458502S
	Session: D796EFA41C4D069F1F47D33AA7217E40
		Recorded request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
Client #3:
	Execution time: PT0.109095913S
	Session: 13A26B7F1EF36E78D266AA300122717A
		Recorded request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
Client #4:
	Execution time: PT0.109206009S
	Session: 4AA7413665A9A6EC874B4B9F79C427AC
		Recorded request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	   Mean: PT0.109331346S
	 Median: PT0.109458502S
	Minimum: PT0.109095913S
	Maximum: PT0.109564961S
Lost sessions:
	   Mean: 0
	 Median: 0
	Minimum: 0
	Maximum: 0
Stale reads (out of 20):
	   Mean: 0
	 Median: 0
	Minimum: 0
	Maximum: 0
****************************************************************
```

According to the report, the implementation produces identifiers for each request of each client in accordance with expectations.

What, then, is the problem with this implementation?

### Issue #1: Non-atomic read-writes

The problem with the above code becomes immediately apparent as soon as we introduce concurrency between requests for a given session.

To demonstrate this using the companion project, we can reconfigure our test execution.
Rather than performing all 20 requests sequentially, let's use a single client, but with 2 concurrent threads:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=tomcat -Dtest.filter=no-mutex -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

The problem with the initial filter implementation is now self-evident:

```
****************************************************************
Client #1:
	Execution time: PT0.065617619S
	Session: C2083E0610F14AD51FF589BC908471A9
		Recorded request IDs: [0, 1, 2, 4, 3, 5, 6, 7, 8, 9, 10, 11, 11, 12, 12, 13, 13, 14, 14, 15]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 11, 12, 12, 13, 13, 14, 14, 15]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.065617619S
Lost sessions:
	0
Stale reads (out of 20):
	4
****************************************************************
```

After sorting the request identifiers recorded by each request, we can see that several requests end up using the same request identifier.

Because the logic that updates the session based on a previous read was not performed atomically, concurrent requests for the same session can read the same previous value from the session, and thus generate the same request identifier.
This behaviour breaks the initial requirement that request identifiers be unique.

§7.7.1 of the Jakarta Servlet Specification describes the semantics of the HttpSession when accessed by multiple request threads:

> Multiple servlets executing request threads may have active access to the same session object at the same time.
> The container must ensure that manipulation of internal data structures representing the session attributes is performed in a thread safe manner.
> The Application Developer has the responsibility for thread safe access to the attribute objects themselves.
> This will protect the attribute collection inside the HttpSession object from concurrent access, eliminating the opportunity for an application to cause that collection to become corrupted.

Therefore, storing a session attribute, whose value is conditional on a previously read value, requires explicit thread-safety guards.

While there are several ways to achieve atomicity when manipulating one or more session attributes, let us first consider the most ubiquitous: thread synchronization via object monitor.

Re-prompt the same free-tier LLM, indicating that the read-write operation requires thread synchronization, and it produces the following revision to its filter implementation:

```java
@WebFilter(urlPatterns = { "/*" })
public class RequestIdentifierFilter extends HttpFilter implements HttpSessionListener {
	public static final String REQUEST_ID_KEY = "x-request-id";
	public static final Integer INITIAL_REQUEST_ID = 0;

	@WebListener
	public static class Listener implements HttpSessionListener {
		@Override
		public void sessionCreated(HttpSessionEvent event) {
			HttpSession session = event.getSession();
			session.setAttribute(REQUEST_ID_KEY, INITIAL_REQUEST_ID);
		}
	}

	@Override
	protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws IOException, ServletException {
		HttpSession session = request.getSession(false);
		Integer requestId = (session != null) ? this.getRequestId(session) : INITIAL_REQUEST_ID;
		// Make request ID available to servlet
		request.setAttribute(REQUEST_ID_KEY, requestId);
		// Record to response header for testing
		response.setIntHeader(REQUEST_ID_KEY, requestId);

		chain.doFilter(request, response);
	}

	private Integer getRequestId(HttpSession session) {
		synchronized (session) {
			Integer previousRequestId = (Integer) session.getAttribute(REQUEST_ID_KEY);
			Integer currentRequestId = previousRequestId + 1;
			session.setAttribute(REQUEST_ID_KEY, currentRequestId);
			return currentRequestId;
		}
	}
}
```

Using the companion project, we can validate this revised filter implementation using 2 threads per client:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=tomcat -Dtest.filter=session-mutex -Dtest.clients=4 -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

Producing a report like the following:

```
****************************************************************
Client #1:
	Execution time: PT0.090913385S
	Session: 99701EC6F93B7ED35CCEB9888FA13967
		Recorded request IDs: [0, 2, 1, 3, 4, 5, 6, 8, 7, 10, 9, 11, 12, 13, 15, 14, 16, 17, 18, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
Client #2:
	Execution time: PT0.090608213S
	Session: A6CB6F21777EF72425533B223483C5C7
		Recorded request IDs: [0, 2, 1, 4, 3, 5, 6, 7, 9, 8, 11, 10, 12, 13, 14, 15, 16, 17, 18, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
Client #3:
	Execution time: PT0.090643488S
	Session: 4ECBDABBF78EF14D235ED77D74EDEE88
		Recorded request IDs: [0, 1, 2, 3, 4, 5, 6, 8, 7, 9, 10, 11, 12, 14, 13, 15, 16, 17, 18, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
Client #4:
	Execution time: PT0.09425997S
	Session: 22A935EDFC449265DCD2B979C1FB2BB7
		Recorded request IDs: [0, 2, 1, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 17, 16, 18, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	   Mean: PT0.091606264S
	 Median: PT0.090913385S
	Minimum: PT0.090608213S
	Maximum: PT0.09425997S
Lost sessions:
	   Mean: 0
	 Median: 0
	Minimum: 0
	Maximum: 0
Stale reads (out of 20):
	   Mean: 0
	 Median: 0
	Minimum: 0
	Maximum: 0
****************************************************************
```

The test results indicate that our concurrency issues are now solved.

That said, look again at our initial requirements.
Which requirement does this filter implementation fail to address?

### Issue #2: Non-portable concurrency controls

If you recall the original requirements for our filter included:

> The code must be portable to a wide array of servlet-based applications and servlet container implementations.

The revised filter implementation above uses the object monitor of the HttpSession to ensure that the session read+write is only performed by a single thread at a time.
However, this choice of mutex relies on an assumption about the servlet container implementation that is not guaranteed by the Jakarta Servlet specification to be true for all containers.

To demonstrate this, we can use our companion project to validate the same filter implementation but deployed to WildFly instead of Tomcat:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=wildfly -Dtest.filter=session-mutex -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

This yields the following:

```
****************************************************************
Client #1:
	Execution time: PT0.103667703S
	Session: 1baztWWq-mBAk9foCt_AU0bmY07AXfandXeI8py4
		Recorded request IDs: [0, 1, 2, 3, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.103667703S
Lost sessions:
	0
Stale reads (out of 20):
	7
****************************************************************
```

What happened?  Why does the same code work fine in Tomcat, but not in WildFly?

Using the object monitor of the HttpSession is only effective so long as `HttpServletRequest.getSession(...)` returns the same object reference for all requests for the same user.

Tomcat's session managers, i.e. implementations of `org.apache.catalina.Manager`, return `org.apache.catalina.session.Session` instances, the implementations of which also implement `jakarta.servlet.http.HttpSession`.

In contrast, session manager implementations in WildFly return instances of `io.undertow.server.session.Session`, which are then wrapped with a specification-specific facade that implements `jakarta.servlet.http.HttpSession`.
Therefore, invocations of `HttpServletRequest.getSession(...)` by different requests for the same user will return different objects, violating the assumption made by the filter, and thus behaving the same as the original filter implementation.

Let's use the companion project to validate the same scenario against other application servers:

OpenLiberty:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=openliberty -Dtest.filter=session-mutex -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.102222496S
	Session: nJmJlyWZP8Wz1MSnngXuEQe
		Recorded request IDs: [0, 1, 2, 3, 4, 6, 5, 7, 8, 10, 9, 12, 11, 13, 14, 16, 15, 17, 18, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.102222496S
Lost sessions:
	0
Stale reads (out of 20):
	0
****************************************************************
```

Payara Micro:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=payara -Dtest.filter=session-mutex -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.125977705S
	Session: 9522cf927320afdb65a653f5e120
		Recorded request IDs: [0, 1, 2, 4, 3, 6, 5, 7, 8, 10, 9, 11, 12, 14, 13, 15, 16, 18, 17, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.125977705S
Lost sessions:
	0
Stale reads (out of 20):
	0
****************************************************************
```

The re-prompted LLM, directed to use an alternate mutex that is compatible with containers whose managed sessions do not directly implement HttpSession, might produce the following revision:

```java
@WebFilter(urlPatterns = { "/*" })
public class RequestIdentifierFilter extends HttpFilter {
	public static final String REQUEST_ID_KEY = "x-request-id";
	public static final Integer INITIAL_REQUEST_ID = 0;

	@WebListener
	public static class Listener implements HttpSessionListener {
		@Override
		public void sessionCreated(HttpSessionEvent event) {
			HttpSession session = event.getSession();
			session.setAttribute(REQUEST_ID_KEY, INITIAL_REQUEST_ID);
		}
	}

	@Override
	protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws IOException, ServletException {
		HttpSession session = request.getSession(false);
		Integer requestId = (session != null) ? this.getRequestId(session) : INITIAL_REQUEST_ID;
		// Make request ID available to servlet
		request.setAttribute(REQUEST_ID_KEY, requestId);
		// Record to response header for testing
		response.setIntHeader(REQUEST_ID_KEY, requestId);

		chain.doFilter(request, response);
	}

	private Integer getRequestId(HttpSession session) {
		synchronized (session.getId()) {
			Integer previousRequestId = (Integer) session.getAttribute(REQUEST_ID_KEY);
			Integer currentRequestId = previousRequestId + 1;
			session.setAttribute(REQUEST_ID_KEY, currentRequestId);
			return currentRequestId;
		}
	}
}
```

Let's use the companion project to verify the portability of this latest revision to the filter:

Tomcat:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=tomcat -Dtest.filter=session-id-mutex -Dtest.clients=2 -Dtest.requests=40 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.096197981S
	Session: 4AB41665D3CE1D4DAD37436A4D42EBBF
		Recorded request IDs: [0, 2, 1, 3, 4, 5, 6, 7, 8, 9, 10, 12, 11, 14, 13, 16, 15, 18, 17, 20, 19, 22, 21, 24, 23, 25, 26, 27, 28, 30, 29, 32, 31, 34, 33, 35, 36, 38, 37, 39]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
	Client failures: 0
Client #2:
	Execution time: PT0.095857874S
	Session: 8C4CAA00A75B60F3D5A5B185B644B50E
		Recorded request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 20, 19, 21, 22, 24, 23, 26, 25, 28, 27, 29, 30, 32, 31, 33, 34, 36, 35, 37, 38, 39]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	   Mean: PT0.096027927S
	 Median: PT0.096197981S
	Minimum: PT0.095857874S
	Maximum: PT0.096197981S
Lost sessions:
	   Mean: 0
	 Median: 0
	Minimum: 0
	Maximum: 0
Stale reads (out of 40):
	   Mean: 0
	 Median: 0
	Minimum: 0
	Maximum: 0
****************************************************************
```

OpenLiberty:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=openliberty -Dtest.filter=session-id-mutex -Dtest.clients=2 -Dtest.requests=40 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.15816471S
	Session: WKJ6he0Bp6llib_jFk-B6pN
		Recorded request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 22, 21, 24, 23, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
	Client failures: 0
Client #2:
	Execution time: PT0.157840543S
	Session: QOoMeLpCsD5NbF7hNN7jnhF
		Recorded request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 14, 13, 15, 16, 17, 18, 19, 20, 21, 22, 24, 23, 26, 25, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	   Mean: PT0.158002626S
	 Median: PT0.15816471S
	Minimum: PT0.157840543S
	Maximum: PT0.15816471S
Lost sessions:
	   Mean: 0
	 Median: 0
	Minimum: 0
	Maximum: 0
Stale reads (out of 40):
	   Mean: 0
	 Median: 0
	Minimum: 0
	Maximum: 0
****************************************************************
```

Payara Micro:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=payara -Dtest.filter=session-id-mutex -Dtest.clients=2 -Dtest.requests=40 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.209256409S
	Session: 01dfc3b89e7c9035c48109e5417f
		Recorded request IDs: [0, 1, 2, 4, 3, 5, 6, 8, 7, 9, 10, 12, 11, 13, 14, 15, 16, 17, 18, 20, 19, 22, 21, 23, 24, 26, 25, 28, 27, 30, 29, 31, 32, 34, 33, 36, 35, 37, 38, 39]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
	Client failures: 0
Client #2:
	Execution time: PT0.202939811S
	Session: 01dfc3bf3fd85fd8428f54728b02
		Recorded request IDs: [0, 2, 1, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 16, 15, 17, 18, 20, 19, 22, 21, 24, 23, 25, 26, 27, 28, 29, 30, 31, 32, 34, 33, 36, 35, 38, 37, 39]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	   Mean: PT0.20609811S
	 Median: PT0.209256409S
	Minimum: PT0.202939811S
	Maximum: PT0.209256409S
Lost sessions:
	   Mean: 0
	 Median: 0
	Minimum: 0
	Maximum: 0
Stale reads (out of 40):
	   Mean: 0
	 Median: 0
	Minimum: 0
	Maximum: 0
****************************************************************
```

WildFly:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=wildfly -Dtest.filter=session-id-mutex -Dtest.clients=2 -Dtest.requests=40 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.153491417S
	Session: dKvuFHyMR-0G0WrnXqQATpIFVrl_eDrCyF4Tzi-z
		Recorded request IDs: [0, 2, 1, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 22, 21, 23, 24, 25, 26, 28, 27, 29, 30, 31, 32, 33, 34, 36, 35, 38, 37, 39]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
	Client failures: 0
Client #2:
	Execution time: PT0.153240076S
	Session: XY_AcVP00TUU2mbMDvFA_3czx9yccV0KbN8XRruo
		Recorded request IDs: [0, 1, 2, 3, 4, 5, 6, 8, 7, 10, 9, 11, 12, 13, 14, 15, 16, 18, 17, 19, 20, 22, 21, 23, 24, 25, 26, 27, 28, 29, 30, 32, 31, 34, 33, 35, 36, 37, 38, 39]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	   Mean: PT0.153365746S
	 Median: PT0.153491417S
	Minimum: PT0.153240076S
	Maximum: PT0.153491417S
Lost sessions:
	   Mean: 0
	 Median: 0
	Minimum: 0
	Maximum: 0
Stale reads (out of 40):
	   Mean: 0
	 Median: 0
	Minimum: 0
	Maximum: 0
****************************************************************
```

As demonstrated in the above reports, the 4 servlet containers tested now function correctly, suggesting that we have solved our previous portability issue.

But have we?

### Issue #3: *Mostly* portable concurrency controls

While this filter implementation works with the 4 servlet containers tested, we cannot say for certain that it will work with every possible container.
The Jakarta Servlet specification does not guarantee that the value returned by `HttpSession.getId()` will return the same object reference for every concurrent request for the same session.

While this may be true for the latest versions of the application servers tested above, it is not *universally* true.

For example, in older releases of WildFly, for distributed web applications, `HttpSession.getId()` would reference the session ID that was parsed from the HTTP header of the current request, and thus would necessarily differ between request threads.
Technically, this is still true in current releases of WildFly, but more on that in a subsequent section.

> [!IMPORTANT]
> While experimenting with various coding agents to see which anti-patterns might emerge, I was surprised to see some suggest to [intern](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/String.html#intern()) the session identifier to resolve any portability issues.
> While it is technically true that `HttpSession.getId().intern()` will guarantee a portable mutex, this facility is not intended for strings with a relatively short lifespan and will degrade the efficacy of the backing static hashtable.

One particular LLM, when re-prompted to use a mutex that is guaranteed to work for any servlet container, made the following suggestion:

```java
@WebFilter(urlPatterns = { "/*" })
public class RequestIdentifierFilter extends HttpFilter {
	public static final String REQUEST_ID_KEY = "x-request-id";
	public static final Integer INITIAL_REQUEST_ID = 0;
	private static final String MUTEX_KEY = "x-request-id-mutex";

	@WebListener
	public static class Listener implements HttpSessionListener {
		@Override
		public void sessionCreated(HttpSessionEvent event) {
			HttpSession session = event.getSession();
			session.setAttribute(REQUEST_ID_KEY, INITIAL_REQUEST_ID);
		}
	}

	@Override
	protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws IOException, ServletException {
		HttpSession session = request.getSession(false);
		Integer requestId = (session != null) ? this.getRequestId(session) : INITIAL_REQUEST_ID;
		// Make request ID available to servlet
		request.setAttribute(REQUEST_ID_KEY, requestId);
		// Record to response header for testing
		response.setIntHeader(REQUEST_ID_KEY, requestId);

		chain.doFilter(request, response);
	}

	private Integer getRequestId(HttpSession session) {
		Object mutex = session.getAttribute(MUTEX_KEY);
		if (mutex == null) {
			mutex = new byte[0];
			session.setAttribute(MUTEX_KEY, mutex);
		}
		synchronized (mutex) {
			Integer previousRequestId = (Integer) session.getAttribute(REQUEST_ID_KEY);
			Integer currentRequestId = previousRequestId + 1;
			session.setAttribute(REQUEST_ID_KEY, currentRequestId);
			return currentRequestId;
		}
	}
}
```

The new revision uses a separate session attribute to store a lightweight mutex that is unique to each session.
In principle, this is a reasonable strategy, but the implementation above is flawed.

Can you spot the problem?

Let's use our companion project to validate this new filter revision.
To better reproduce the problem, let's increase the number of request threads:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=tomcat -Dtest.filter=lazy-session-attribute-mutex -Dtest.clients=1 -Dtest.requests=10 -Dtest.threads=10 -Dtest.verbose=true
```

It may take a few attempts, but eventually you should see a report like:

```
****************************************************************
Client #1:
	Execution time: PT0.059186352S
	Session: 7D9C7AFD07C8B53272A3FEDCAEC937F6
		Recorded request IDs: [0, 1, 3, 1, 2, 6, 7, 5, 4, 8]
		  Sorted request IDs: [0, 1, 1, 2, 3, 4, 5, 6, 7, 8]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.059186352S
Lost sessions:
	0
Stale reads (out of 10):
	1
****************************************************************
```

### Issue #4: Non-atomic put-if-absent session operations

This new revision makes the same mistake as the original version of the filter.
The logic that lazily creates the mutex if it does not yet exist relies on put-if-absent semantics, which, unless performed atomically, will be prone to a stale read.

But how can we safely control creation of the `x-request-id-mutex` without yet another mutex, the creation of which will also need to be performed safely?

Just as we used the `HttpSessionListener.sessionCreated(...)` event to store the initial request ID in the session, we can do the same with its mutex.

The result is the following filter implementation, which is now both thread-safe and portable :tada::

```java
@WebFilter(urlPatterns = { "/*" })
public class RequestIdentifierFilter extends HttpFilter {
	public static final String REQUEST_ID_KEY = "x-request-id";
	public static final Integer INITIAL_REQUEST_ID = 0;
	private static final String MUTEX_KEY = "x-request-id-mutex";

	@WebListener
	public static class Listener implements HttpSessionListener {
		@Override
		public void sessionCreated(HttpSessionEvent event) {
			HttpSession session = event.getSession();
			session.setAttribute(MUTEX_KEY, new byte[0]);
			session.setAttribute(REQUEST_ID_KEY, INITIAL_REQUEST_ID);
		}
	}

	@Override
	protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws IOException, ServletException {
		HttpSession session = request.getSession(false);
		Integer requestId = (session != null) ? this.getRequestId(session) : INITIAL_REQUEST_ID;
		// Make request ID available to servlet
		request.setAttribute(REQUEST_ID_KEY, requestId);
		// Record to response header for testing
		response.setIntHeader(REQUEST_ID_KEY, requestId);

		chain.doFilter(request, response);
	}

	private Integer getRequestId(HttpSession session) {
		synchronized (session.getAttribute(MUTEX_KEY)) {
			Integer previousRequestId = (Integer) session.getAttribute(REQUEST_ID_KEY);
			Integer currentRequestId = previousRequestId + 1;
			session.setAttribute(REQUEST_ID_KEY, currentRequestId);
			return currentRequestId;
		}
	}
}
```

You can validate the correctness of this last filter revision against our 4 containers:

OpenLiberty:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=openliberty -Dtest.filter=session-attribute-mutex -Dtest.clients=1 -Dtest.requests=10 -Dtest.threads=10 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.079942837S
	Session: nnIuaiHoXWfsq7jyPIYDnWc
		Recorded request IDs: [0, 1, 2, 3, 4, 5, 7, 6, 8, 9]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.079942837S
Lost sessions:
	0
Stale reads (out of 10):
	0
****************************************************************
```

Payara Micro:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=payara -Dtest.filter=session-attribute-mutex -Dtest.clients=1 -Dtest.requests=10 -Dtest.threads=10 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.077526814S
	Session: c21ffebb790257858d4e27d8c077
		Recorded request IDs: [0, 3, 7, 8, 1, 6, 5, 2, 9, 4]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.077526814S
Lost sessions:
	0
Stale reads (out of 10):
	0
****************************************************************
```

Tomcat:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=tomcat -Dtest.filter=session-attribute-mutex -Dtest.clients=1 -Dtest.requests=10 -Dtest.threads=10 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.065798734S
	Session: D2BD8C1500181E12F4A1AFE8DEB8CBF7
		Recorded request IDs: [0, 2, 3, 1, 4, 5, 6, 7, 8, 9]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.065798734S
Lost sessions:
	0
Stale reads (out of 10):
	0
****************************************************************
```

WildFly:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=wildfly -Dtest.filter=session-attribute-mutex -Dtest.clients=1 -Dtest.requests=10 -Dtest.threads=10 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.104295413S
	Session: RJrukBZn7Bt4j0LatomvYiVFn9OfZChnWE0zvDtf
		Recorded request IDs: [0, 2, 1, 3, 4, 5, 6, 7, 8, 9]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9]
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.104295413S
Lost sessions:
	0
Stale reads (out of 10):
	0
****************************************************************
```

## Distributed Environments

According to [&sect;7.7.2 of the Jakarta Servlet specification](https://jakarta.ee/specifications/servlet/6.1/jakarta-servlet-spec-6.1.html#distributed-environments) provided that the container ensures:

> that manipulation of internal data structures representing the session attributes is performed in a thread safe manner

... and provided that the application ensures:

> thread safe access to the attribute objects themselves.

... and ...

> all requests that are part of a session [are] handled by one JVM at a time

... then:

> the Application Developer is ensured that there are no additional concurrency issues beyond those encountered in a non-distributed container.

From this we can conclude that our filter implementation above *should* function correctly when deployed to a cluster of servers.

We can use our companion project to easily validate the same filter implementation using a cluster of servers.
The test directs all requests for a given user to a specific server, and after all responses are received, queries each server in the cluster to validate the request identifier session attributes.

Let's validate each container using a cluster of 3 servers:

OpenLiberty (using Hazelcast):

```bash
$ ./mvnw verify -pl servlet -Dtest.container=openliberty -Dtest.filter=session-attribute-mutex -Dtest.servers=3 -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.113755862S
	Session: x_2OGlqAdHKzE4YHZ2zZMRS
		Recorded request IDs: [0, 2, 1, 4, 3, 5, 6, 8, 7, 9, 10, 11, 12, 13, 14, 16, 15, 17, 18, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Last request ID:
		server-1: 19
		server-2: 19
		server-3: 19
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.113755862S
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

Payara Micro (using Hazelcast):

```bash
$ ./mvnw verify -pl servlet -Dtest.container=payara -Dtest.filter=session-attribute-mutex -Dtest.servers=3 -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.132695416S
	Session: e3d8a0e05ed65343cd9553dfa020
		Recorded request IDs: [0, 2, 1, 4, 3, 5, 6, 8, 7, 9, 10, 12, 11, 13, 14, 16, 15, 17, 18, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Last request ID:
		server-1: 19
		server-2: 0
		server-3: 0
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.132695416S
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

Tomcat (using BackupManager and Tribes):

```bash
$ ./mvnw verify -pl servlet -Dtest.container=tomcat -Dtest.filter=session-attribute-mutex -Dtest.servers=3 -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.072346555S
	Session: F6FA55FDCAAB10EEF1E3D5025F0499AA
		Recorded request IDs: [0, 1, 2, 4, 3, 6, 5, 8, 7, 9, 10, 11, 12, 13, 14, 16, 15, 18, 17, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Last request ID:
		server-1: 19
		server-2: 19
		server-3: 19
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.072346555S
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

WildFly (using embedded Infinispan):

```bash
$ ./mvnw verify -pl servlet -Dtest.container=wildfly -Dtest.filter=session-attribute-mutex -Dtest.servers=3 -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.149765213S
	Session: SANwak9ro2NWx8qZUVyKfqKsAlhhmWGC-4gG5CnJ
		Recorded request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 12, 11, 14, 13, 15, 16, 17, 18, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Last request ID:
		server-1: 19
		server-2: 19
		server-3: 19
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.149765213S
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

Take a closer look at the results from Payara Micro.
After server-1 receives responses for all 20 requests, the test queries server-2 and server-3, where the session is found, but the session attribute storing the request identifier still has its initial value.
What is going on?

### Issue #5: Certified &ne; Compliant

The Jakarta Servlet specification includes a test compatibility kit (TCK), the tests of which must pass successfully in order for a container implementation to be certified as Jakarta EE compatible.

Unfortunately, even though distributed sessions were defined by the specification over a quarter of a century ago, as of today, there is not a single test in the Jakarta Servlet TCK that validates distributed web application behaviour in a cluster.
Consequently, the extent to which a given application server is actually compliant with a given specification is limited by the test coverage required for certification.

Additionally, an application server that provides multiple configuration options (e.g. alternate session manager implementations) is only required to validate the compliance of one of them to be certified as compatible with a given Jakarta specification.

As a result, distributed web application containers can deviate from the specification in subtle, and some not so subtle, ways.

This appears to be the case with Payara Micro, using its default distributed session manager - which, as far as I can tell, is behaviour inherited from [Tomcat's persistent session manager](https://github.com/apache/tomcat/blob/main/java/org/apache/catalina/session/PersistentManagerBase.java#L642) by way of Glassfish.
Specifically, when querying an existing session from a server from which it did not originate, i.e. server-2 and server-3, Payara loads the session from its Hazelcast store, after which each server triggers a session creation event, causing the existing session attribute to be overridden with the initial value.

This causes the counter-intuitive condition where a session creation event is triggered for a session whose `HttpSession.isNew()` returns false.

While this certainly *feels* wrong, what does the specification actually say about this?

The Jakarta Servlet specification describes the `HttpSessionListener` as a listener of session lifecycle events, invoked when:

> An HttpSession has been created, invalidated, or timed out.

Did server-2 and server-3 create the HttpSession with ID `e3d8a0e05ed65343cd9553dfa020`?
Does "created" refer to the creation of the HttpSession object, or the logical session it represents?

As with most Jakarta specifications, many of the finer details are left to javadoc.

The [javadoc for `HttpSessionListener`](https://jakarta.ee/specifications/platform/11/apidocs/jakarta/servlet/http/HttpSessionListener.html#sessionCreated(jakarta.servlet.http.HttpSessionEvent)) defines each lifecycle event notification:
<dl>
<dt>`sessionCreated(HttpSessionEvent)`</dt>
<dd>Receives notification that a session has been created.</dd>
<dt>`sessionDestroyed(HttpSessionEvent)`</dt>
<dd>Receives notification that a session is about to be invalidated.</dd>
</dl>

If the `sessionCreated` event is meant to be triggered on construction of the HttpSession object, we would expect the corresponding `sessionDestroyed` event to trigger upon object finalisation, i.e. the inverse of construction.
Since the `sessionDestroyed` event is not explicitly a JVM-specific event, but rather refers to the logical session, we can deduce that the intention of the specification is that the `sessionCreated` event refers to the creation of the *logical* session, and not on construction of an `HttpSession` object within a given JVM.

Secondly, the specification already specifies events that more closely correspond to HttpSession construction/finalisation within the JVM, i.e. the HttpSessionActivationListener.

Going back to our execution using Payara Micro (and indeed any session manager based on Tomcat's [PersistentManager](https://github.com/apache/tomcat/blob/main/java/org/apache/catalina/session/PersistentManagerBase.java)), server-2 and server-3 did not create the session in question, they merely activated it.

With this in mind, we can establish the full state diagram for the events of a session:

```mermaid
stateDiagram
	[*] --> Active : sessionCreated
	Active --> Passive : sessionWillPassivate
	Passive --> Active : sessionDidActivate
	Active --> Invalidated : sessionDestroyed
	Active --> Expired : sessionDestroyed
	Invalidated --> [*]
	Expired --> [*]
```

Notably, `sessionCreated` and `sessionDestroyed` are single action events, while sessionWillPassivate and sessionDidActivate events can occur zero or more times, with a ratio of 1:1.

Lastly, in our example, server-2 and server-3 obtained their session reference via [`HttpServletRequest.getSession(false)`](https://jakarta.ee/specifications/platform/11/apidocs/jakarta/servlet/http/HttpServletRequest.html#getSession(boolean)).
The specification describes this boolean parameter as:

> create - true to create a new session for this request if necessary; false to return null if there's no current session

This implies that calling `HttpServletRequest.getSession(boolean)` using `false` for the `create` parameter should not trigger a session creation event.

Interestingly, session managers based on [Tomcat's ClusterManager](https://github.com/apache/tomcat/blob/main/java/org/apache/catalina/ha/session/ClusterManagerBase.java) do *not* behave this way, i.e. requests for newly replicated sessions do not trigger a session creation event; further evidence that this is aberrant behaviour.

We can work around this, in a manner compatible with other containers, by making sure that our sessionCreated(...) logic is restricted to new sessions only:

```java
@WebFilter(urlPatterns = { "/*" })
public class RequestIdentifierFilter extends HttpFilter {
	public static final String REQUEST_ID_KEY = "x-request-id";
	public static final Integer INITIAL_REQUEST_ID = 0;
	private static final String MUTEX_KEY = "x-request-id-mutex";

	@WebListener
	public static class Listener implements HttpSessionListener {
		@Override
		public void sessionCreated(HttpSessionEvent event) {
			HttpSession session = event.getSession();
			// Payara Micro workaround
			if (session.isNew()) {
				session.setAttribute(MUTEX_KEY, new byte[0]);
				session.setAttribute(REQUEST_ID_KEY, INITIAL_REQUEST_ID);
			}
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
		synchronized (session.getAttribute(MUTEX_KEY)) {
			Integer previousRequestId = (Integer) session.getAttribute(REQUEST_ID_KEY);
			Integer currentRequestId = previousRequestId + 1;
			session.setAttribute(REQUEST_ID_KEY, currentRequestId);
			return currentRequestId;
		}
	}
}
```

Using the companion project, you can enable the use of this workaround for Payara Micro via the `-Dtest.workarounds` flag:

```bash
$ ./mvnw verify -pl servlet -Dtest.container=payara -Dtest.workarounds -Dtest.filter=session-attribute-mutex -Dtest.servers=3 -Dtest.requests=20 -Dtest.threads=2 -Dtest.verbose=true
```

```
****************************************************************
Client #1:
	Execution time: PT0.121986752S
	Session: c78966c5a7178c3534ec166e5406
		Recorded request IDs: [0, 1, 2, 4, 3, 5, 6, 7, 8, 9, 10, 12, 11, 14, 13, 16, 15, 18, 17, 19]
		  Sorted request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
		Expected request IDs: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
	Last request ID:
		server-1: 19
		server-2: 19
		server-3: 19
	Client failures: 0
----------------------------------------------------------------
Execution time:
	PT0.121986752S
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

... after which, Payara Micro behaves as it should.

## Session attribute mutability

As you may have noticed, there is a more efficient way we could have implemented this filter.

Since the request identifier of our example filter is a monotonically increasing number, rather than using thread synchronization to update an immutable session attribute, we could have circumvented many of our concurrency issues by using an `AtomicInteger`.

Next time, we will explore a variation of our example servlet filter using an atomic, but mutable, session attribute, and observe its behaviour in various distributed containers.

*Paul Ferraro*<br>*Software Developer, IBM*<br/>*Clustering lead for WildFly and JBoss Enterprise Application Platform*

[&laquo; Part I: Interpreting the Specification](specification.md) | [Part III: Session Attribute Mutability &raquo;](mutability.md)

