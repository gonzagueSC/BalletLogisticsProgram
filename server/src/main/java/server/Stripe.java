package server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Stripe over its plain HTTP API (no SDK): the few calls PointeHQ makes, and webhook signature checks. Card details never
 * reach this server; Stripe's own pages take them.
 * Settings: STRIPE_SECRET_KEY, STRIPE_PRICE (the monthly plan's price ID), STRIPE_CAMPUS_PRICE (optional: the monthly
 * price of each campus past the first; without it extra campuses are free), STRIPE_WEBHOOK_SECRET (this account's events)
 * and STRIPE_CONNECT_WEBHOOK_SECRET (events from studios' own accounts, for tuition payments).
 */
final class Stripe {

	private static final ObjectMapper JSON = new ObjectMapper();
	// shortcut: Stripe is called while the studio's requests wait their turn (ServerMain.inStudio), so calls are kept
	// short; move the calls outside the studio's turn if Stripe's slowness ever holds up a studio.
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
	private static final long TOLERANCE_SECONDS = 300; // Stripe's own default: older signed events are refused as replays

	private final String secretKey;
	final String price, campusPrice;
	private final List<String> webhookSecrets;
	private final URI api;

	/** api is Stripe's address; the checks pass a stand-in. */
	Stripe ( String secretKey, String price, String campusPrice, List<String> webhookSecrets, URI api ) {

		this.secretKey = secretKey;
		this.price = price;
		this.campusPrice = campusPrice == null || campusPrice.isBlank() ? null : campusPrice;
		this.webhookSecrets = webhookSecrets.stream().filter(s -> s != null && !s.isBlank()).toList();
		this.api = api;

	}

	/** Stripe from the environment, or null when it isn't set up (sign-ups and payments are then turned off). */
	static Stripe fromEnvironment () {

		String key = System.getenv("STRIPE_SECRET_KEY");
		if ( key == null || key.isBlank() ) return null;
		return new Stripe(key, System.getenv("STRIPE_PRICE"), System.getenv("STRIPE_CAMPUS_PRICE"), java.util.Arrays.asList(System.getenv("STRIPE_WEBHOOK_SECRET"), System.getenv("STRIPE_CONNECT_WEBHOOK_SECRET")),
			   URI.create("https://api.stripe.com/"));

	}

	/** POSTs form parameters to a Stripe API path ("v1/checkout/sessions"); account acts on a studio's own Stripe account. */
	JsonNode post ( String path, Map<String, String> params, String account ) throws IOException, InterruptedException { return post(path, params, account, null); }

	/** As post; once (Stripe's Idempotency-Key) makes a repeat of the same call return the first answer instead of acting twice. */
	JsonNode post ( String path, Map<String, String> params, String account, String once ) throws IOException, InterruptedException {

		String body = params.entrySet().stream().map(e -> enc(e.getKey()) + "=" + enc(e.getValue())).collect(Collectors.joining("&"));
		HttpRequest.Builder request = HttpRequest.newBuilder(api.resolve(path)).header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body));
		if ( once != null ) request.header("Idempotency-Key", once);
		return send(path, request, account);

	}

	/** Reads a Stripe object ("v1/subscriptions/sub_…"); account reads from a studio's own Stripe account. */
	JsonNode get ( String path, String account ) throws IOException, InterruptedException {

		return send(path, HttpRequest.newBuilder(api.resolve(path)).GET(), account);

	}

	/** Deletes a Stripe object ("v1/subscriptions/sub_…" cancels it now). */
	JsonNode delete ( String path ) throws IOException, InterruptedException {

		return send(path, HttpRequest.newBuilder(api.resolve(path)).DELETE(), null);

	}

	private JsonNode send ( String path, HttpRequest.Builder request, String account ) throws IOException, InterruptedException {

		request.timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + secretKey);
		if ( account != null ) request.header("Stripe-Account", account);
		HttpResponse<String> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
		JsonNode reply = JSON.readTree(response.body());
		if ( response.statusCode() >= 300 ) // Stripe's error type and code only: its message can echo what was sent
			throw new IOException("Stripe refused " + path + ": " + response.statusCode() + " " + reply.path("error").path("type").asText() + " " + reply.path("error").path("code").asText());
		return reply;

	}

	/** The event in payload when its Stripe-Signature header is valid and recent; null otherwise (a forged or replayed call). */
	JsonNode verifiedEvent ( String payload, String header, Instant now ) throws IOException {

		if ( payload == null || header == null ) return null;
		String timestamp = null;
		List<String> signatures = new java.util.ArrayList<>();
		for ( String part : header.split(",") ) {
			String[] pair = part.strip().split("=", 2);
			if ( pair.length != 2 ) continue;
			if ( pair[0].equals("t") ) timestamp = pair[1];
			if ( pair[0].equals("v1") ) signatures.add(pair[1]);
		}
		if ( timestamp == null || !timestamp.matches("\\d{1,12}") || Math.abs(now.getEpochSecond() - Long.parseLong(timestamp)) > TOLERANCE_SECONDS ) return null;
		for ( String secret : webhookSecrets ) {
			byte[] expected = HexFormat.of().formatHex(hmac(secret, timestamp + "." + payload)).getBytes(StandardCharsets.UTF_8);
			for ( String sent : signatures )
				if ( MessageDigest.isEqual(expected, sent.getBytes(StandardCharsets.UTF_8)) ) return JSON.readTree(payload);
		}
		return null;

	}

	static byte[] hmac ( String secret, String text ) {

		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
		} catch ( java.security.GeneralSecurityException e ) {
			throw new IllegalStateException("HMAC-SHA256 is part of every Java runtime", e);
		}

	}

	private static String enc ( String s ) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

}
