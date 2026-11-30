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

package com.liferay.portal.init.servlet.filter.internal;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.servlet.FilterChain;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.junit.Assert;
import org.junit.Test;

import org.osgi.framework.ServiceRegistration;

/**
 * @author Arena
 */
public class InitFilterTest {

	@Test
	public void testRequestsAfterTheFirstRunConcurrently() throws Exception {
		final InitFilter initFilter = new InitFilter();

		final AtomicInteger unregistrations = new AtomicInteger();

		initFilter.setServiceRegistration(
			_newProxy(ServiceRegistration.class, unregistrations));

		final CountDownLatch firstInside = new CountDownLatch(1);
		final CountDownLatch releaseFirst = new CountDownLatch(1);
		final CountDownLatch laterInside = new CountDownLatch(2);

		ExecutorService executorService = Executors.newFixedThreadPool(3);

		try {
			Future<Boolean> first = executorService.submit(
				_newRequest(
					initFilter,
					new FilterChain() {

						@Override
						public void doFilter(
								ServletRequest request,
								ServletResponse response)
							throws java.io.IOException {

							firstInside.countDown();

							_await(releaseFirst, 10);
						}

					}));

			Assert.assertTrue(firstInside.await(10, TimeUnit.SECONDS));

			FilterChain laterFilterChain = new FilterChain() {

				@Override
				public void doFilter(
						ServletRequest request, ServletResponse response)
					throws java.io.IOException {

					laterInside.countDown();

					// Both later requests must be inside the chain at once

					if (!_await(laterInside, 5)) {
						throw new java.io.IOException(
							"Requests after the first one were serialized");
					}
				}

			};

			Future<Boolean> second = executorService.submit(
				_newRequest(initFilter, laterFilterChain));
			Future<Boolean> third = executorService.submit(
				_newRequest(initFilter, laterFilterChain));

			// The first request after startup still runs alone

			Thread.sleep(300);

			Assert.assertEquals(2, laterInside.getCount());

			releaseFirst.countDown();

			Assert.assertTrue(first.get(10, TimeUnit.SECONDS));
			Assert.assertTrue(second.get(10, TimeUnit.SECONDS));
			Assert.assertTrue(third.get(10, TimeUnit.SECONDS));

			Assert.assertEquals(0, laterInside.getCount());
			Assert.assertEquals(1, unregistrations.get());
		}
		finally {
			executorService.shutdownNow();
		}
	}

	private static boolean _await(CountDownLatch countDownLatch, int seconds) {
		try {
			return countDownLatch.await(seconds, TimeUnit.SECONDS);
		}
		catch (InterruptedException ie) {
			return false;
		}
	}

	private Callable<Boolean> _newRequest(
		final InitFilter initFilter, final FilterChain filterChain) {

		return new Callable<Boolean>() {

			@Override
			public Boolean call() throws Exception {
				initFilter.processFilter(
					_newProxy(HttpServletRequest.class, null),
					_newProxy(HttpServletResponse.class, null), filterChain);

				return true;
			}

		};
	}

	@SuppressWarnings("unchecked")
	private <T> T _newProxy(
		Class<T> clazz, final AtomicInteger unregistrations) {

		InvocationHandler invocationHandler = new InvocationHandler() {

			@Override
			public Object invoke(Object proxy, Method method, Object[] args) {
				String name = method.getName();

				if (name.equals("unregister")) {
					unregistrations.incrementAndGet();
				}
				else if (name.equals("hashCode")) {
					return System.identityHashCode(proxy);
				}
				else if (name.equals("equals")) {
					return proxy == args[0];
				}
				else if (method.getReturnType() == boolean.class) {
					return false;
				}
				else if (method.getReturnType() == int.class) {
					return 0;
				}

				return null;
			}

		};

		return (T)Proxy.newProxyInstance(
			clazz.getClassLoader(), new Class<?>[] {clazz}, invocationHandler);
	}

}
