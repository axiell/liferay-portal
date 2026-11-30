/**
 * Copyright (c) 2000-present Liferay, Inc. All rights reserved.
 *
 * This library is free software; you can redistribute it and/or modify it under
 * the terms of the GNU Lesser General Public License as published by the Free
 * Software Foundation; either version 2.1 of the License, or (at your option)
 * any later version.
 *
 * This library is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU Lesser General Public License for more
 * details.
 */

package com.liferay.portal.model.impl;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.servlet.ServletContext;

import com.liferay.registry.BasicRegistryImpl;
import com.liferay.registry.RegistryUtil;

import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * @author Arena
 */
public class PortletImplTimestampTest {

	@BeforeClass
	public static void setUpClass() {
		RegistryUtil.setRegistry(new BasicRegistryImpl());
	}

	@Test
	public void testConcurrentFirstCallsWalkTheContextOnce() throws Exception {
		final AtomicInteger rootListings = new AtomicInteger();

		ServletContext servletContext = _newServletContext(rootListings);

		PortletAppImpl portletAppImpl = new PortletAppImpl("arena-portlet");

		portletAppImpl.setServletContext(servletContext);

		int threads = 16;

		final CountDownLatch startLatch = new CountDownLatch(1);

		List<Callable<Long>> callables = new ArrayList<>();

		for (int i = 0; i < threads; i++) {
			final PortletImpl portletImpl = new PortletImpl(0, "portlet_" + i);

			portletImpl.setPortletApp(portletAppImpl);

			callables.add(
				new Callable<Long>() {

					@Override
					public Long call() throws Exception {
						startLatch.await();

						return portletImpl.getTimestamp();
					}

				});
		}

		ExecutorService executorService = Executors.newFixedThreadPool(threads);

		try {
			List<Future<Long>> futures = new ArrayList<>();

			for (Callable<Long> callable : callables) {
				futures.add(executorService.submit(callable));
			}

			startLatch.countDown();

			for (Future<Long> future : futures) {
				Assert.assertEquals(
					Long.valueOf(0), future.get(30, TimeUnit.SECONDS));
			}
		}
		finally {
			executorService.shutdownNow();
		}

		Assert.assertEquals(1, rootListings.get());
	}

	private ServletContext _newServletContext(
		final AtomicInteger rootListings) {

		final Map<String, Object> attributes = new ConcurrentHashMap<>();

		InvocationHandler invocationHandler = new InvocationHandler() {

			@Override
			public Object invoke(Object proxy, Method method, Object[] args)
				throws Throwable {

				String name = method.getName();

				if (name.equals("getAttribute")) {
					return attributes.get(args[0]);
				}

				if (name.equals("setAttribute")) {
					attributes.put((String)args[0], args[1]);

					return null;
				}

				if (name.equals("getResourcePaths")) {
					rootListings.incrementAndGet();

					// Slow, like a bundle walk, so the callers overlap the walks overlap

					Thread.sleep(200);

					return Collections.emptySet();
				}

				if (name.equals("getServletContextName")) {
					return "arena-portlet";
				}

				if (name.equals("hashCode")) {
					return System.identityHashCode(proxy);
				}

				if (name.equals("equals")) {
					return proxy == args[0];
				}

				return null;
			}

		};

		return (ServletContext)Proxy.newProxyInstance(
			ServletContext.class.getClassLoader(),
			new Class<?>[] {ServletContext.class}, invocationHandler);
	}

}
