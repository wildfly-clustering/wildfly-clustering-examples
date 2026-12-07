/*
 * Copyright The WildFly Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package org.wildfly.clustering.session.container.servlet.examples;

import java.util.concurrent.atomic.AtomicInteger;

import jakarta.servlet.http.HttpSession;

/**
 * A request identifier filter managed as a mutable AtomicInteger.
 * @author Paul Ferraro
 */
public class AtomicIntegerRequestIdentifierFilter extends AbstractRequestIdentifierFilter<AtomicInteger> {
	private static final long serialVersionUID = 2933347474895361068L;

	/** Default constructor */
	public AtomicIntegerRequestIdentifierFilter() {
		super(AtomicInteger::new);
	}

	@Override
	Integer next(AtomicInteger previousRequestId) {
		return previousRequestId.incrementAndGet();
	}

	@Override
	Integer current(AtomicInteger requestId) {
		return requestId.get();
	}

	@Override
	public Integer getCurrentRequestId(HttpSession session) {
		AtomicInteger requestId = this.readRequestId(session);
		Integer currentRequestId = this.next(requestId);
		if (areWorkaroundsEnabled(session.getServletContext())) {
			this.writeRequestId(session, requestId);
		}
		return currentRequestId;
	}
}
