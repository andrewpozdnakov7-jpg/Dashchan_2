package com.mishiranu.dashchan.chan.vichan;

import chan.content.ChanConfiguration;

public class ItalianChanConfiguration extends ChanConfiguration {
	public ItalianChanConfiguration() {
		setDefaultName("Anonimo");
	}
	@Override
	public Board obtainBoardConfiguration(String boardName) {
		Board board = new Board();
		board.allowCatalog = true;
		board.allowSearch = true;
		return board;
	}

	@Override
	public Statistics obtainStatisticsConfiguration() {
		Statistics statistics = new Statistics();
		statistics.postsSent = false;
		statistics.threadsCreated = false;
		return statistics;
	}
}
