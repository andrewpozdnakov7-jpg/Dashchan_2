package com.mishiranu.dashchan.ui.navigator.page;

import android.os.Bundle;
import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModel;
import com.mishiranu.dashchan.chan.arhivach.ArhivachChanPerformer;
import com.mishiranu.dashchan.chan.arhivach.ArhivachQuery;
import com.mishiranu.dashchan.content.model.ErrorItem;
import java.util.List;

/** Activity navigation state for the single Arhivach listing and its temporary filter editor. */
public final class ArhivachFilterState extends ViewModel {
	private final SavedStateHandle state;

	// Keep the already loaded rows in memory only, never parcel a long tag list into the back stack.
	record TagReturn(String token, String query, List<ArhivachChanPerformer.TagSuggestion> rows,
			int page, int first, int offset, ErrorItem failure) {}
	TagReturn tagReturn;

	public ArhivachFilterState(SavedStateHandle state) { this.state = state; }

	public ArhivachQuery applied() { return ArhivachQuery.fromBundle(state.<Bundle>get("applied")); }
	public ArhivachQuery draft() {
		Bundle draft = state.get("draft");
		return draft != null ? ArhivachQuery.fromBundle(draft) : applied();
	}
	public void begin() { tagReturn = null; setDraft(applied()); }
	public void setDraft(ArhivachQuery query) { state.set("draft", query.toBundle()); }
	public void apply() {
		state.set("applied", draft().toBundle());
		state.remove("draft");
	}
	public void clear() {
		state.set("applied", ArhivachQuery.DEFAULT.toBundle());
		state.remove("draft");
	}
}
