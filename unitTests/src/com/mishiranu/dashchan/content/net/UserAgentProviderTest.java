package com.mishiranu.dashchan.content.net;

import org.junit.Assert;
import org.junit.Test;

public class UserAgentProviderTest {
	private static final String PREFIX = "Mozilla/5.0 (Linux; Android 10; K; wv) " +
			"AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/";
	private static final String SUFFIX = ".0.0.0 Mobile Safari/537.36";

	@Test
	public void keepsOnlyChromiumMajor() {
		Assert.assertEquals(PREFIX + "150" + SUFFIX,
				UserAgentProvider.fromWebViewVersion("150.0.6724.102"));
	}

	@Test
	public void discardsProviderSpecificBuildSuffix() {
		Assert.assertEquals(PREFIX + "124" + SUFFIX,
				UserAgentProvider.fromWebViewVersion("124.0.6367.82 custom build"));
	}

	@Test
	public void usesPrivacySafeFallbackForUnexpectedInput() {
		String expected = PREFIX + "100" + SUFFIX;
		Assert.assertEquals(expected, UserAgentProvider.fromWebViewVersion(null));
		Assert.assertEquals(expected, UserAgentProvider.fromWebViewVersion(""));
		Assert.assertEquals(expected, UserAgentProvider.fromWebViewVersion("0.1.2.3"));
		Assert.assertEquals(expected, UserAgentProvider.fromWebViewVersion("1234567.1.2.3"));
		Assert.assertEquals(expected, UserAgentProvider.fromWebViewVersion("Chrome/150.0.6724.102"));
	}

	@Test
	public void acceptsMajorOnlyVersion() {
		Assert.assertEquals(PREFIX + "147" + SUFFIX,
				UserAgentProvider.fromWebViewVersion("147"));
	}
}
