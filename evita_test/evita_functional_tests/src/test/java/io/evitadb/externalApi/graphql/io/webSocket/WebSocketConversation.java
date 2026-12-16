/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2026
 *
 *   Licensed under the Business Source License, Version 1.1 (the "License");
 *   you may not use this file except in compliance with the License.
 *   You may obtain a copy of the License at
 *
 *   https://github.com/FgForrest/evitaDB/blob/master/LICENSE
 *
 *   Unless required by applicable law or agreed to in writing, software
 *   distributed under the License is distributed on an "AS IS" BASIS,
 *   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *   See the License for the specific language governing permissions and
 *   limitations under the License.
 */

package io.evitadb.externalApi.graphql.io.webSocket;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linecorp.armeria.common.HttpHeaderNames;
import com.linecorp.armeria.common.HttpMethod;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.RequestHeaders;
import com.linecorp.armeria.common.websocket.CloseWebSocketFrame;
import com.linecorp.armeria.common.websocket.WebSocket;
import com.linecorp.armeria.common.websocket.WebSocketCloseStatus;
import com.linecorp.armeria.common.websocket.WebSocketFrame;
import com.linecorp.armeria.common.websocket.WebSocketFrameType;
import com.linecorp.armeria.common.websocket.WebSocketWriter;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.externalApi.http.EventLoopSubscriber;
import io.evitadb.externalApi.http.RoutableWebSocket;
import io.evitadb.externalApi.http.WebSocketHandler;
import org.reactivestreams.Subscriber;
import org.reactivestreams.Subscription;

import javax.annotation.Nonnull;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Client side of one WebSocket served by a {@link WebSocketHandler}. No port is opened: the frames travel through
 * real Armeria streams and are processed on the event loop of the request, exactly as behind a server.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public final class WebSocketConversation implements AutoCloseable {
	/** Longest wait for a frame that must arrive. */
	private static final int TIMEOUT_SECONDS = 30;
	/**
	 * Number of rounds {@link #settle()} runs on the event loop. A frame schedules its result, the result schedules
	 * the subscription and the subscription schedules its signals, so a few rounds are enough for every follow-up.
	 */
	private static final int SETTLE_ROUNDS = 10;
	private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

	/** One worker lets a submitted barrier await all previously scheduled subscription work. */
	private final ScheduledExecutorService worker =
		Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory());
	/** Context of the upgrade request; its event loop processes all frames. */
	private final ServiceRequestContext context;
	/** Receives server frames and controls transport demand. */
	private final FrameCollector collector = new FrameCollector();
	/** Frames sent by the client. */
	private final WebSocketWriter clientFrames = WebSocket.streaming();
	/** Frames received from the server and not read by the test yet. */
	private final BlockingQueue<WebSocketFrame> serverFrames = new LinkedBlockingQueue<>();

	/**
	 * Opens the socket.
	 *
	 * @param handler     handler serving the socket
	 * @param subprotocol subprotocol requested by the client
	 * @throws Exception when the handler fails to accept the socket
	 */
	public WebSocketConversation(@Nonnull WebSocketHandler handler, @Nonnull String subprotocol) throws Exception {
		this(handler, subprotocol, Long.MAX_VALUE);
	}

	/**
	 * Opens a socket with an initial frame budget, which the client can replenish.
	 *
	 * @param handler handler serving the socket
	 * @param subprotocol subprotocol requested by the client
	 * @param initialDemand number of frames the client accepts immediately
	 * @throws Exception when the handler fails to accept the socket
	 */
	public WebSocketConversation(
		@Nonnull WebSocketHandler handler, @Nonnull String subprotocol, long initialDemand
	) throws Exception {
		try {
			final HttpRequest request = HttpRequest.of(
				RequestHeaders.of(HttpMethod.GET, "/", HttpHeaderNames.SEC_WEBSOCKET_PROTOCOL, subprotocol)
			);
			this.context = ServiceRequestContext.builder(request).build();
			this.context.setAttr(EventLoopSubscriber.SUBSCRIPTION_EXECUTOR, this.worker);
			final WebSocket outgoing = this.context.eventLoop()
				.submit(() -> handler.handle(this.context, new RoutableWebSocket(this.clientFrames, "/")))
				.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
			outgoing.subscribe(this.collector, this.context.eventLoop());
			runOnEventLoop(() -> this.collector.subscription.request(initialDemand));
		} catch (Exception | Error failure) {
			this.worker.shutdownNow();
			throw failure;
		}
	}

	/**
	 * Allows the socket to deliver more server frames.
	 *
	 * @param count number of additional frames to accept
	 * @throws Exception when the frame request fails
	 */
	public void requestFrames(long count) throws Exception {
		runOnEventLoop(() -> this.collector.subscription.request(count));
	}

	/**
	 * Requests frames and runs an action before the event loop can process the resulting callbacks.
	 *
	 * @param count number of additional frames to accept
	 * @param afterRequest action to run immediately after requesting the frames
	 * @throws Exception when the request or the action fails
	 */
	void requestFrames(long count, @Nonnull Runnable afterRequest) throws Exception {
		runOnEventLoop(() -> {
			this.collector.subscription.request(count);
			afterRequest.run();
		});
	}

	/**
	 * Sends text messages. Messages passed in one call are processed back to back with nothing in between, as frames
	 * that arrive in one TCP segment are.
	 *
	 * @param messages the messages
	 * @throws Exception when the frames cannot be processed
	 */
	public void send(@Nonnull String... messages) throws Exception {
		runOnEventLoop(() -> {
			for (String message : messages) {
				this.clientFrames.write(message);
			}
		});
	}

	/**
	 * Sends a single frame of any type.
	 *
	 * @param frame the frame
	 * @throws Exception when the frame cannot be processed
	 */
	public void send(@Nonnull WebSocketFrame frame) throws Exception {
		runOnEventLoop(() -> this.clientFrames.write(frame));
	}

	/**
	 * Sends a text message and loses the connection right after it.
	 *
	 * @param message the message
	 * @throws Exception when the frame cannot be processed
	 */
	public void sendAndDisconnect(@Nonnull String message) throws Exception {
		runOnEventLoop(() -> {
			this.clientFrames.write(message);
			this.clientFrames.abort();
		});
		settle();
	}

	/**
	 * Closes the socket normally, by the closing frame.
	 *
	 * @throws Exception when the frame cannot be processed
	 */
	@Override
	public void close() throws Exception {
		if (!this.worker.isShutdown()) {
			try {
				if (this.clientFrames.isOpen()) {
					runOnEventLoop(this.clientFrames::close);
				}
				settle();
			} finally {
				this.worker.shutdownNow();
			}
		}
	}

	/**
	 * Loses the connection without the closing frame.
	 *
	 * @throws Exception when the loss cannot be processed
	 */
	public void disconnect() throws Exception {
		runOnEventLoop(this.clientFrames::abort);
		settle();
	}

	/**
	 * Waits for the next message from the server.
	 *
	 * @return the parsed message
	 * @throws Exception when no message arrives or it is not a JSON
	 */
	@Nonnull
	public JsonNode nextMessage() throws Exception {
		final WebSocketFrame frame = nextFrame();
		assertEquals(WebSocketFrameType.TEXT, frame.type(), () -> "Expected a message, got " + frame);
		return OBJECT_MAPPER.readTree(frame.text());
	}

	/**
	 * Waits for the next frame from the server.
	 *
	 * @return the frame
	 * @throws InterruptedException when the waiting thread is interrupted
	 */
	@Nonnull
	public WebSocketFrame nextFrame() throws InterruptedException {
		final WebSocketFrame frame = this.serverFrames.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		assertNotNull(frame, "The server sent no frame");
		return frame;
	}

	/**
	 * Waits for the server to close the socket; the closing frame must be the next one.
	 *
	 * @param expectedCode code the socket must be closed with
	 * @return the reason carried by the frame
	 * @throws InterruptedException when the waiting thread is interrupted
	 */
	public String awaitClose(int expectedCode) throws InterruptedException {
		final WebSocketFrame frame = nextFrame();
		final CloseWebSocketFrame closeFrame = assertInstanceOf(
			CloseWebSocketFrame.class, frame, () -> "Expected the closing frame, got " + frame.text()
		);
		final WebSocketCloseStatus status = closeFrame.status();
		assertNotNull(status, "The closing frame must carry a code");
		assertEquals(expectedCode, status.code(), "The socket was closed with a wrong code");
		return status.reasonPhrase();
	}

	/**
	 * Asserts that the server sends nothing more in reaction to anything that has happened so far.
	 *
	 * @throws Exception when the event loop does not settle
	 */
	public void assertSilence() throws Exception {
		settle();
		assertNull(this.serverFrames.peek(), "The server must not send anything more");
	}

	/**
	 * Drains work alternating between the event loop and the subscription worker. Neither executor alone
	 * covers the round trip from handling an input frame through publisher registration to the next frame.
	 *
	 * @throws Exception when the event loop does not settle
	 */
	public void settle() throws Exception {
		for (int i = 0; i < SETTLE_ROUNDS; i++) {
			runOnEventLoop(() -> {
			});
			this.worker.submit(() -> {
			}).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		}
	}

	/**
	 * Checks whether a thread belongs to this socket's event loop.
	 *
	 * @param thread thread performing a socket action
	 * @return whether the thread owns the event loop
	 */
	public boolean isEventLoopThread(@Nonnull Thread thread) {
		return this.context.eventLoop().inEventLoop(thread);
	}

	/**
	 * Runs the action on the event loop of the socket and waits for it.
	 *
	 * @param action the action
	 * @throws Exception when the action fails
	 */
	public void runOnEventLoop(@Nonnull Runnable action) throws Exception {
		this.context.eventLoop().submit(action).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
	}

	/**
	 * Collects the frames the server sends.
	 */
	private final class FrameCollector implements Subscriber<WebSocketFrame> {

		/** Transport subscription used to grant demand for server frames. */
		private Subscription subscription;

		@Override
		public void onSubscribe(@Nonnull Subscription subscription) {
			this.subscription = subscription;
		}

		@Override
		public void onNext(@Nonnull WebSocketFrame frame) {
			WebSocketConversation.this.serverFrames.add(frame);
		}

		@Override
		public void onError(@Nonnull Throwable failure) {
			// the end of the stream is visible to a client only as the closing frame
		}

		@Override
		public void onComplete() {
			// the end of the stream is visible to a client only as the closing frame
		}
	}
}
