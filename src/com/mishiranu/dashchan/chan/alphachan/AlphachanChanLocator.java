package com.mishiranu.dashchan.chan.alphachan;

import android.net.Uri;
import com.mishiranu.dashchan.chan.apachan.ApachanChanLocator;

public class AlphachanChanLocator extends ApachanChanLocator {
	static final String HOST = "xn--80aaa6bm3bw1b.xn--p1ai";

	public AlphachanChanLocator() {
		super(HOST);
		addConvertableChanHost("альфачан.рф");
	}

	@Override
	public boolean isBoardUri(Uri uri) {
		return super.isBoardUri(uri) && !"/myposts.php".equals(uri.getPath());
	}
}
