# Distributed Web Applications, Redux

The Jakarta Servlet specification describes the HttpSession as the primary mechanism for managing server-side state on behalf of an application user.

Version 2.2, released in 1999, was the first version to describe the requirements and responsibilities of a servlet container implementation when a web application is deployed to multiple servlet containers for the purpose of providing scalability and quality of service features, e.g. failover and load balancing.

Fast-forward a quarter of a century later to the latest version (now 6.1), and the general descriptions and requirements have changed very little.

In general, there remains a fair amount of ambiguity with respect to consistency guarantees for session state.
To make matters worse, the test compatibility kit (TCK), used to verify that a given container implementation correctly implements the specification, continues to have no test coverage for distributable web applications.

As a result, container implementations vary widely in how they behave, and most importantly, in how reliably they can preserve the state of an application user between requests.
Consequently, applications rely increasingly less on server-side session state, opting instead for proprietary solutions, resulting in a vendor lock-in.

This article is the first in a series that aims to de-mystify this feature, analysing what the specification says (or does not) about the requirements for both application developers and container implementors; and comparing how different containers behave to see what guarantees they can (or cannot) make.

## Part I: Interpreting the specification

In its glossary, the [Jakarta Servlet specification](https://jakarta.ee/specifications/servlet/6.1/jakarta-servlet-spec-6.1.html) defines a distributable web application as:

> A web application that is written so that it can be deployed in a web container distributed across multiple Java virtual machines running on the same host or different hosts.

What does this mean in practice?  Why would an application prefer (or not) to be distributable?

[§10.1](https://jakarta.ee/specifications/servlet/6.1/jakarta-servlet-spec-6.1.html#web-applications-within-web-servers) of the specification provides us with some additional context:

> By default, an instance of a web application must run on one JVM at any one time.
> This behavior can be overridden if the application is marked as “distributable” via its deployment descriptor.
> An application marked as distributable must obey a more restrictive set of rules than is required of a normal web application.
> These rules are set out throughout this specification.

Why should there be any limit on the number of JVMs on which a non-distributable web application can run?

We get a further clue in [§7](https://jakarta.ee/specifications/servlet/6.1/jakarta-servlet-spec-6.1.html#sessions), titled "Sessions", within [§7.7.2](https://jakarta.ee/specifications/servlet/6.1/jakarta-servlet-spec-6.1.html#distributed-environments), titled "Distributed Environments", that begins, albeit abruptly, with this sentence:

> Within an application marked as distributable, all requests that are part of a session must be handled by one JVM at a time.

Given this, we can safely infer that §10.1 must refer specifically to stateful web applications, i.e. with per-user application state.

A couple of paragraphs later, we get this:

> The Container Provider can ensure scalability and quality of service features like load-balancing and failover by having the ability to move a session object, and its contents, from any active node of the distributed system to a different node of the system.

From this, we can conclude a few things:

* A distributable web application is one that may run on multiple JVMs, and whose sessions, i.e. per-user application state, remains accessible beyond the lifespan of the JVM in which it originated.
* A web application can leverage the distributable feature to improve its scalability, i.e. ability to handle an increasingly larger volume of requests/users.
* A web application can leverage the distributable feature to improve the availability of its application user state, i.e. allowing user sessions to survive and remain accessible beyond the lifespan of the JVM on which they were created.

While implementations will vary widely between container implementations, the mechanisms they employ generally fall into one of two categories: shared persistence or distributed caching; with differing characteristics and compromises.

### Shared Persistence

Shared persistence is the process by which application state is written to shared storage, e.g. a database, memory datagrid, etc.
This means that sessions can now be accessed by any server, greatly improving the availability of application user state.

However, because any server can also update a given session, if active sessions are cached within the JVM heap of any server, then any updates require cluster-wide invalidation.

```mermaid
flowchart TD
	C1(Client-1)
	C2(Client-2)
	CM(Client-M)
	LB[Gateway]
	subgraph Server-1
		A1[Application]
		SM1[Session Manager]
		A1 --> SM1
	end
	subgraph Server-2
		A2[Application]
		SM2[Session Manager]
		A2 --> SM2
	end
	subgraph Server-N
		AN[Application]
		SMN[Session Manager]
		AN --> SMN
	end
	S[(Shared store)]
	C1 --> LB
	C2 --> LB
	CM --> LB
	LB --> Server-1
	LB --> Server-2
	LB --> Server-N
	SM1 <--> S
	SM2 <--> S
	SMN <--> S
```

#### Shared persistence: Scalability

In general, deployments using shared persistence can more easily scale than those using distributed caching.
By delegating the responsibility of storage, a cluster using shared persistence promises linear scalability.

Ignoring constraints of the persistence store itself, for a server of cluster size N, the total heap capacity of the cluster, i.e. the total number of active sessions, can be defined as:

&sum;C<sub>H</sub> = C<sub>H</sub> * N, where C<sub>H</sub> = heap capacity per server

In practice, the extent to which a shared persistence deployment can scale its heap will be ultimately constrained by the scalability of the shared persistence store itself.

#### Shared persistence: Availability

Using shared persistence, application state availability is largely determined by the availability guarantees of the underlying shared persistent store.
Therefore using a fault tolerant persistent store is essential.

#### Shared persistence: Performance

In general, shared persistence-based deployments are less performant than those using distributed caching.
Requests for a given session require reading from, and ultimately writing to, the shared persistent store.
To mitigate this cost, container implementations may opt to use a local cache of sessions to avoid the need to read from the persistent store.
However, even when a server receives a request for an existing session that exists in the server's cache, we need to be sure that there is not a more recent version in the shared persistent store (that was cached on some other cluster member).
Container implementations will have varying solutions for this, ranging from cluster-wide invalidation to pure optimism.
For large clusters, the increased network utilisation due to invalidations can quickly erode the benefits of local caching.

### Distributed caching

A deployment using distributed caching stores one or more copies of session state on other cluster members, i.e. replicas.

```mermaid
flowchart TD
	C1(Client-1)
	C2(Client-2)
	CM(Client-M)
	LB[Gateway]
	C1 --> LB
	C2 --> LB
	CM --> LB
	subgraph Server-1
		A1[Application]
		SM1[Session Manager]
		S1[(Local Store)]
		A1 --> SM1
		SM1 -. Passivate .-> S1
		S1 -. Activate .-> SM1
	end
	subgraph Server-2
		A2[Application]
		SM2[Session Manager]
		S2[(Local Store)]
		A2 --> SM2
		SM2 -. Passivate .-> S2
		S2 -. Activate .-> SM2
	end
	subgraph Server-N
		AN[Application]
		SMN[Session Manager]
		SN[(Local Store)]
		AN --> SMN
		SMN -. Passivate .-> SN
		SN -. Activate .-> SMN
	end
	LB --> Server-1
	LB --> Server-2
	LB --> Server-N
```

The term "replication" is the process by which updates to session state are applied to other replicas.
The term "full replication" to refers to the special case where the number of replicas is, by definition, the same as the cluster size.

Full replication tends to be less complex than using a fixed number of replicas, since state is always available locally, and replication targets are always known.
In contrast, when using a fixed number of replicas:

* Every cluster member must be able to identify which cluster members hold replicas of a given session
** To determine from where to locate a given session
** To determine to which cluster members a given session needs to be replicated
* Replicas require re-assignment as cluster membership changes
** Re-assignment when cluster membership size decreases is essential, so that we preserve availability by retaining a consistent number of replicas per session
** Re-assignment when cluster membership size increases is highly desirable, so that replicas are evenly distributed between cluster members

The mechanics of replica assignment will vary between container implementations.

#### Distributed caching: Scalability

In general, deployments using distributed caching are less scalable than those using shared persistence.
For a server of cluster size N, where a given session has R replicas, the total heap capacity of the cluster, i.e. the total number of active sessions, can be defined as:

&sum;C<sub>H</sub> = C<sub>H</sub> * N / R, where C<sub>H</sub> = heap capacity per server

For a deployment using full replication, i.e. where R = N, this becomes:

&sum;C<sub>H</sub> = C<sub>H</sub>

Therefore, a deployment using full replication *cannot* scale its heap capacity by adding new cluster members, since each cluster member must store every session created by every cluster member.
To mitigate this, distributed caching systems, especially those using full replication, usually employ some type of local passivation, where excess or idle sessions are migrated from JVM heap to durable storage, often to the local filesystem.

In practice, this means that full replication should be reserved for small clusters, that are otherwise not heap constrained by application user state.

#### Distributed caching: Availability

In a deployment using distributed caching, the availability of user state is directly determined by the number of replicas.
A deployment configured to use R replicas can lose R - 1 members without losing any user state, without regard to how replicas are assigned.
Therefore, a deployment using full replication can lose N - 1 members, i.e. all but 1, without losing user state.

Interestingly, this means that the availability of application state is inversely proportional to the cluster's ability to scale its effective heap size.
Most deployments should prefer the smallest number of replicas allowable given the resilience needs of the application, since every additional replica degrades the effective heap size of the cluster.

#### Distributed caching: Performance

In general, deployments using distributed caching are more performant than those using shared persistence, provided that requests are handled by servers that are replicas of the session to which they are associated.
This preference between session and cluster member, a.k.a. session affinity, will be explored in a future section.
In the event that a request is handled by a cluster member for which the associated session does *not* have affinity, state needs to be loaded from a replica on request start and its replicas updated on request completion, degrading request performance to be on par with shared persistence.

## Distributable web applications, in practice

We started this section by looking at how the Jakarta Servlet specification defines a distributable web application:

> A web application that is written so that it can be deployed in a web container distributed across multiple Java virtual machines running on the same host or different hosts.

Next time, we will explore what it means to write an application "so that it can be deployed in a web container distributed across multiple [JVMs]", and identify some common issues faced by application developers.

*Paul Ferraro*<br>*Software Developer, IBM*<br/>*Clustering lead for WildFly and JBoss Enterprise Application Platform*

[Part II: Concurrency &raquo;](Concurrency.md)
