# Distributed web applications using the Jakarta Servlet API

The example application and test client of this module aims to validate the ability of a servlet container to retain consistency of a monotonically increasing request identifier persisted within a distributed session.

The example web application contains 3 components:

1. A servlet filter that attaches a unique request identifier, implemented as a monotonically increasing integer, to each request (as an HttpServletRequest attribute) for a given user session.
1. A simple servlet that records the session and request identifiers to the response (as headers).
1. A web.xml deployment descriptor indicating the application is distributable.

The included integration test creates a web application archive (WAR) containing the servlet, a chosen filter implementation, and a minimal web.xml.
The test starts one or more servers, using a configured container implementation and configured cluster size, and deploys the application to each server.
The test then routes a session-establishing request for each client to a server (distributing requests to different servers, if there are multiple), recording the initial request identifier per session.
Once complete, each client sends a configurable number of requests using a configurable number of threads at a configurable interval, recording the session and request identifiers from the response headers.
After all requests from all clients have complete, each client queries each server for its previous (i.e. last generated) request identifier.
Provided the chosen servlet filter implementation is thread-safe and compatible with the chosen servlet container implementation, we should expect:

* No failed requests
* No lost sessions, i.e. each client should have recorded exactly 1 session identifier
* No lost session attributes, i.e. the recorded request identifiers for each session should only contain 1 initial request identifier, i.e. as recorded by the initial session-establishing requests.
* No dirty reads, i.e. the recorded request identifiers for each session should be distinct.
* No lost writes, i.e. the final request identifier read from each server should the expected value.

For example, after a client performs 100 requests, each server should report 100 as the last request ID.

## Usage

The integration test of the example application was designed to validate the ability of a distributed servlet container to guarantee consistency of application user state when modified frequently in the absence of server failures.
The following system properties may be used to customise the test configuration:

| Property | Possible values | Default | Description |
| --- | --- | --- | --- |
| `test.container` | openliberty<br/>payara<br/>tomcat<br/>wildfly | *Required* | Specifies the name of the distributed servlet container implementation. Please feel free to propose additional container options or to suggest configuration improvements for existing containers via pull request.
| `test.container.version` | &nbsp; | latest | Specifies a specific version of the `test.container`.
| `test.container.compliance` | false<br/>true | false | When true, the default configuration of the container will be modified, if necessary, to enforce stricter servlet specification compliance, e.g. to support mutable session attributes.
| `test.spring` | hazelcast<br/>infinispan/embedded<br/>infinispan/remote<br/>redis | &nbsp; | When specified, the web application will be instrumented to use Spring Session with the specified session repository implementation, overriding the configured container's default session management. N.B. Most spring session repositories require `test.workarounds=true` to workaround missing session creation events.
| `test.filter` | [no-mutex](#no-mutex)<br/>[session-mutex](#session-mutex)<br/>[session-id-mutex](#session-id-mutex)<br/>[lazy-session-attribute-mutex](#lazy-session-attribute-mutex)<br/>[session-attribute-mutex](#session-attribute-mutex)<br/>[atomic](#atomic) | atomic | Specifies the filter implementation to use in the deployed test application. See descriptions below for details.
| `test.workarounds` | false<br/>true | false | Enables the use of workarounds in filter implementation itself that cannot be otherwise remedied via `test.container.compliance=true`.
| `test.servers` | 1 - 8 | 1 | Specifies the number of servers, i.e. cluster size, to which the example application will be deployed.
| `test.clients` | &gt; 0 | 1 | Specifies the number of clients, i.e. distinct sessions.
| `test.requests` | &gt; 0 | 100 | Specifies the number of requests initiated per client.
| `test.request-duration` | &ge; PT0S | PT0S  | Specifies the duration of time for which each request should wait before sending a response, for the purpose of emulating a real-world request cost.
| `test.threads` | &gt; 0 | 1 | Specifies the number of invocation threads per client, effectively limiting concurrency of requests for a given session. `test.threads=1` implies sequential request invocation per session.
| `test.interval` | &ge; PT0S | PT0S | Specifies the interval between request invocations per client thread, specified as a duration in IS0-8601 format. e.g. `test.interval=PT0.1s` indicates an 100 millisecond interval. When `test.threads=1`, requests per client are sent at a fixed interval. When `test.threads` &gt; 1, requests per client are sent at a fixed rate.
| `test.failover-ratio` | 0.0 - 1.0 | 0.0 | This defines the likelihood (specified as a ratio between 0 and 1) that a request for a given session will be routed to a different cluster member than the previous request. Has no effect if `test.servers=1`, e.g. `test.failover-ratio=0.01` means that approximately 1 out of every 100 requests will be routed to (and subsequently stick to) a random server. `test.failover-ratio=0.0` means that no request will be routed to a random server, implying perfect stickiness. `test.failover-ratio=1.0` means that every request will be routed to a random server, implying no stickiness.

### Container-specific properties
| Container | Property | Possible values | Default | Description |
| --- | --- | --- | --- | --- |
| openliberty | `test.container.openliberty.write-contents` | `ALL_SESSION_ATTRIBUTES`<br/>`GET_AND_SET_ATTRIBUTES`<br/>`ONLY_SET_ATTRIBUTES` | `ONLY_SET_ATTRIBUTES` | Configures the writeContents attribute of [httpSession configuration](https://openliberty.io/docs/latest/reference/config/httpSessionCache.html).
| payara | `test.container.payara.persistence-scope` | `session`<br/>`modified-session`<br/>`modified-attribute` | `session` | Configures the persistenceScope within the [store-properties of the session-manager](https://docs.azul.com/payara-community/technical-documentation/payara-server-documentation/application-deployment/elements-of-deployment-descriptors.html#store-properties)
| wildfly | `test.container.wildfly.granularity` | `SESSION`<br/>`ATTRIBUTE` | SESSION | Configures the [granularity attribute of a session-management resource](https://docs.wildfly.org/42/High_Availability_Guide.html#session_granularity)
| wildfly | `test.container.wildfly.marshaller` | `JBOSS`<br/>`PROTOSTREAM` | JBOSS | Configures the [marshaller attribute of a session-management resource](https://docs.wildfly.org/42/High_Availability_Guide.html#session_attribute_marshalling)

### Filter implementations

* <a name="no-mutex"></a>`no-mutex`
  * Request identifiers are stored in the HttpSession using an immutable Integer, with no regard for concurrency/atomicity.
  * Expect dirty reads when `test.threads` &gt; 1 and lost writes when `test.servers` &gt; 1.
* <a name="session-mutex"></a>`session-mutex`
  * Request identifiers are stored in the HttpSession using an immutable Integer, using the object monitor of the HttpSession to ensure thread-safety.
  * This implementation relies on assumptions not guaranteed by the Jakarta Servlet specification.
  * It may behave correctly, or the same as `no-mutex`, depending on the container implementations, and is therefore not portable.
* <a name="session-id-mutex"></a>`session-id-mutex`
  * Request identifiers are stored in the HttpSession using an immutable Integer, using the object monitor of the session identifier to ensure thread-safety.
  * This implementation relies on assumptions not guaranteed by the Jakarta Servlet specification.
  * It may behave correctly, or the same as `no-mutex`, depending on the container implementations, and is therefore not portable.
* <a name="lazy-session-attribute-mutex"></a>`lazy-session-attribute-mutex`
  * Request identifiers are stored in the HttpSession using an immutable Integer, using the object monitor of a separate lazily created session attribute to ensure thread-safety.
  * Because mutex creation itself is not thread-safe, so expect a low probability of dirty reads when `test.threads` &gt; 1 and lost writes when `test.servers` &gt; 1.
* <a name="session-attribute-mutex"></a>`session-attribute-mutex`
  * Request identifiers are stored in the HttpSession using an immutable Integer, using the object monitor of a separate session attribute to ensure thread-safety.
  * This implementation should be portable to any distributed container.
* <a name="atomic"></a>`atomic`
  * Request identifiers are stored in the HttpSession using a mutable AtomicInteger.
  * While this implementation is thread-safe, and complies with the application requirements specified by the Jakarta Servlet specification, it fails in some distributed containers unless `test.container.compliance=true` or `test.workarounds=true` when `test.servers` &gt; 1.

### Examples

The following command will deploy the example distrbutable application using the `no-mutex` filter implementation to a single OpenLiberty server, and validate the application state of a single client after 100 sequential requests:

```shell
mvn verify -Dtest.container=openliberty -Dtest.filter=no-mutex
```

The following command will deploy the example application using the `atomic` filter implementation to a cluster of 3 WildFly servers, and validate the application state of 10 clients after 10000 requests via 4 threads each, using a failover-ratio of 100%, i.e. with random routing:

```shell
mvn verify -Dtest.container=wildfly -Dtest.filter=atomic -Dtest.servers=3 -Dtest.clients=10 -Dtest.requests=10000 -Dtest.threads=4 -Dtest.failover-ratio=1.0
```

The following command will deploy the example application using the `session-attribute-mutex` filter implementation with Spring-specific workarounds enabled, instrumented with Spring Session with a Redis session repository, to 2 Tomcat servers, and validate the application state of 10 clients after 5000 requests via 2 threads each, using a failover-ratio of 10%:

```shell
mvn verify -Dtest.container=tomcat -Dtest.spring=redis -Dtest.workarounds=true -Dtest.filter=session-attribute-mutex  -Dtest.servers=2 -Dtest.clients=10 -Dtest.requests=1000 -Dtest.threads=2 -Dtest.failover-ratio=0.1
```
