/*
 * Copyright The WildFly Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package org.wildfly.clustering.session.container.servlet.examples;

import java.io.IOException;
import java.io.Serial;
import java.util.Collections;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;

/**
 * A servlet filter that provides a unique identifier to requests for a given session.
 * @author Paul Ferraro
 * @param <T> the session attribute type
 */
public abstract class AbstractRequestIdentifierFilter<T> extends HttpFilter implements RequestIdentifierProvider, HttpSessionListener {
	/** The identifier for requests with no or newly associated sessions. */
	static final Integer INITIAL_REQUEST_ID = 0;
	static final String ENABLE_WORKAROUNDS = "enable-workarounds";
	static final String SPRING = "spring";

	@Serial
	private static final long serialVersionUID = -4671914387598405965L;
	/** Logger for this filter */
	final System.Logger logger = System.getLogger(this.getClass().getCanonicalName());
	/** The session attribute type */
	private final Function<Integer, T> mapper;

	AbstractRequestIdentifierFilter(Function<Integer, T> mapper) {
		this.mapper = mapper;
	}

	static boolean areWorkaroundsEnabled(ServletContext context) {
		return context.getAttribute(ENABLE_WORKAROUNDS) == Boolean.TRUE;
	}

	static boolean isSpring(ServletContext context) {
		return context.getAttribute(SPRING) == Boolean.TRUE;
	}

	@Override
	public void init(FilterConfig config) {
		ServletContext context = config.getServletContext();
		Optional.ofNullable(config.getInitParameter(ENABLE_WORKAROUNDS)).filter(Boolean::parseBoolean).ifPresent(ignore -> config.getServletContext().setAttribute(ENABLE_WORKAROUNDS, Boolean.TRUE));
		if (context.getAttribute(ENABLE_WORKAROUNDS) == Boolean.TRUE) {
			this.logger.log(System.Logger.Level.WARNING, "Enabling container implementation-specific workarounds.");
		}
		try {
			config.getServletContext().getClassLoader().loadClass("org.springframework.session.Session");
			this.logger.log(System.Logger.Level.WARNING, "Spring Session detected.");
			context.setAttribute(SPRING, Boolean.TRUE);
		} catch (Throwable e) {
			// Ignore
		}
	}

	@Override
	public void sessionCreated(HttpSessionEvent event) {
		HttpSession session = event.getSession();
		if (!session.isNew()) {
			this.logger.log(System.Logger.Level.WARNING, "Servlet specification violation: HttpSessionListener.sessionCreated({0}) event was triggered for an existing session with attributes: {1}", session.getId(), Collections.list(session.getAttributeNames()).stream().collect(Collectors.toMap(Function.identity(), session::getAttribute)));
			if (areWorkaroundsEnabled(session.getServletContext())) return;
		}
		session.setAttribute(REQUEST_ID_KEY, this.mapper.apply(INITIAL_REQUEST_ID));
	}

	@Override
	protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws IOException, ServletException {
		HttpSession session = request.getSession(false);
		Integer requestId = Optional.ofNullable(session).map(!request.getMethod().equals("HEAD") ? this::getCurrentRequestId : this::getPreviousRequestId).orElse(INITIAL_REQUEST_ID);
		request.setAttribute(REQUEST_ID_KEY, requestId);
		try {
			chain.doFilter(request, response);
		} finally {
			// Spring Session workaround
			if (isSpring(request.getServletContext()) && areWorkaroundsEnabled(request.getServletContext())) {
				session = request.getSession(false);
				// Spring Session defers to the SessionRepository to trigger session creation events - and most neglect to do this!
				if ((session != null) && session.isNew() && (session.getAttribute(REQUEST_ID_KEY) == null)) {
					this.logger.log(System.Logger.Level.WARNING, "Servlet specification violation: Manually initiating missing HttpSessionListener.sessionCreated({0}) event.", session.getId());
					this.sessionCreated(new HttpSessionEvent(session));
				}
			}
		}
	}

	/**
	 * Returns the request identifier for the current request from the specified session, if one exists.
	 * @param session the current session
	 * @return the request identifier for the current request from the specified session, if one exists.
	 */
	@SuppressWarnings("unchecked")
	T readRequestId(HttpSession session) {
		T value = (T) session.getAttribute(REQUEST_ID_KEY);
		this.logger.log(System.Logger.Level.TRACE, "HttpSession.getAttribute({0}) = {1}", REQUEST_ID_KEY, value);
		return Objects.requireNonNull(value, REQUEST_ID_KEY);
	}

	/**
	 * Writes the specified request identifier to the session
	 * @param session the existing session
	 * @param requestId the current request identifier
	 */
	void writeRequestId(HttpSession session, T requestId) {
		this.logger.log(System.Logger.Level.TRACE, "HttpSession.setAttribute({0}, {1})", REQUEST_ID_KEY, requestId);
		session.setAttribute(REQUEST_ID_KEY, requestId);
	}

	/**
	 * Returns the next request identifier given the previous identifier.
	 * @param requestId the previous identifier
	 * @return the next request identifier given the previous identifier.
	 */
	abstract Integer next(T requestId);

	/**
	 * Returns the request identifier from its session storage type.
	 * @param requestId a request identifier in its session storage type
	 * @return the request identifier
	 */
	abstract Integer current(T requestId);

	/**
	 * Returns the request identifier for the previous request, using the previous identifier from the specified session.
	 * @param session the current session
	 * @return the request identifier for the previous request, using the previous identifier from the specified session.
	 */
	Integer getPreviousRequestId(HttpSession session) {
		return this.current(this.readRequestId(session));
	}

	/**
	 * Returns the request identifier for the current request, using the previous identifier from the specified session.
	 * @param session the current session
	 * @return the request identifier for the current request, using the previous identifier from the specified session.
	 */
	Integer getCurrentRequestId(HttpSession session) {
		return this.next(this.readRequestId(session));
	}
}
