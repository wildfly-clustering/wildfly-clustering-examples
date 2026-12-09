/*
 * Copyright The WildFly Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package org.wildfly.clustering.session.container.servlet.examples;

import java.io.IOException;
import java.io.Serial;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * A simple servlet that records the session identifier to the response header.
 * <dl>
 * <dt>GET/HEAD</dt>
 * <dd>Records session identifier to response header, if one exists</dd>
 * <dt>PUT</dt>
 * <dd>Records session identifier to response header, creating if necessary</dd>
 * <dt>DELETE</dt>
 * <dd>Invalidates session, if one exists</dd>
 * </dl>
 * @author Paul Ferraro
 */
@WebServlet(urlPatterns = SessionServlet.PATH)
public class SessionServlet extends HttpServlet implements RequestIdentifierProvider {
	static final String NAME = "session";
	static final String PATH = "/" + NAME;
	static final String SESSION = "session-id";
	static final String DURATION = "request-duration";

	private static final System.Logger LOGGER = System.getLogger(SessionServlet.class.getName());
	@Serial
	private static final long serialVersionUID = -5189993114817119720L;

	/** Default constructor */
	public SessionServlet() {
		// Do nothing
	}

	@Override
	protected void service(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		Integer requestId = this.getRequestId(request);
		LOGGER.log(System.Logger.Level.DEBUG, "[{0}] {5} {1} {2}{3} with cookies: {4}", requestId, request.getMethod(), request.getRequestURL(), (request.getQueryString() != null) ? "?" + request.getQueryString() : "", Optional.ofNullable(request.getCookies()).map(Stream::of).orElse(Stream.empty()).collect(Collectors.toMap(Cookie::getName, Cookie::getValue)), Optional.ofNullable(request.getSession(false)).map(session -> java.util.Collections.list(session.getAttributeNames()).stream().collect(Collectors.toMap(Function.identity(), session::getAttribute))).orElse(java.util.Map.of()));
		response.addIntHeader(REQUEST_ID_KEY, requestId);

		super.service(request, response);
	}

	@Override
	protected void doHead(HttpServletRequest request, HttpServletResponse response) {
		record(request.getSession(false), response);
	}

	@Override
	protected void doGet(HttpServletRequest request, HttpServletResponse response) {
		delay(request);
		record(request.getSession(false), response);
	}

	@Override
	protected void doPost(HttpServletRequest request, HttpServletResponse response) {
		delay(request);
		record(request.getSession(true), response);
	}

	@Override
	protected void doDelete(HttpServletRequest request, HttpServletResponse response) {
		HttpSession session = request.getSession(false);
		if (session != null) {
			record(session, response);
			session.invalidate();
		}
	}

	private static void delay(HttpServletRequest request) {
		// Emulate request processing
		String durationValue = request.getParameter(DURATION);
		if (durationValue != null) {
			Duration duration = Duration.parse(durationValue);
			if (!duration.isNegative() && !duration.isZero()) {
				try {
					Thread.sleep(duration.toMillis());
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
		}
	}

	private static void record(HttpSession session, HttpServletResponse response) {
		if (session != null) {
			response.addHeader(SESSION, session.getId());
		}
	}
}
