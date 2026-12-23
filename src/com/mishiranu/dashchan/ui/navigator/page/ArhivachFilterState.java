package com.mishiranu.dashchan.ui.navigator.page;

import android.os.Bundle;
import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModel;
import com.mishiranu.dashchan.chan.arhivach.ArhivachQuery;

/** Activity navigation state for the single Arhivach listing and its temporary filter editor. */
public final class ArhivachFilterState extends ViewModel {
	private final SavedStateHandle state;

	public ArhivachFilterState(SavedStateHandle state) { this.state = state; }

	public ArhivachQuery applied() { return ArhivachQuery.fromBundle(state.<Bundle>get("applied")); }
	public ArhivachQuery draft() {
		Bundle draft = state.get("draft");
		return draft != null ? ArhivachQuery.fromBundle(draft) : applied();
	}
	public void begin() { setDraft(applied()); }
	public void setDraft(ArhivachQuery query) { state.set("draft", query.toBundle()); }
	public void apply() {
		ArhivachQuery previous = applied(), next = draft();
		var previousIds = previous.tags().stream().map(tag -> tag.id()).collect(java.util.stream.Collectors.toSet());
		var nextIds = next.tags().stream().map(tag -> tag.id()).collect(java.util.stream.Collectors.toSet());
		if (previous.sort() != next.sort() || previous.period() != next.period() || !previousIds.equals(nextIds)
				|| !java.util.Objects.equals(previous.from(), next.from()) || !java.util.Objects.equals(previous.to(), next.to())) {
			state.set("applied", next.toBundle());
		}
		state.remove("draft");
	}
	public void clear() {
		state.set("applied", ArhivachQuery.DEFAULT.toBundle());
		state.remove("draft");
	}
}
