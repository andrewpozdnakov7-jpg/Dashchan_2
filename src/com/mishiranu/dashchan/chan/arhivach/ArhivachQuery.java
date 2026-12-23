package com.mishiranu.dashchan.chan.arhivach;

import android.os.Bundle;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** Search state belongs to an Arhivach listing, independently of the local text filter. */
public record ArhivachQuery(List<ArhivachChanPerformer.Tag> tags, Sort sort, Period period,
		String from, String to) {
	public static final int MAX_TAGS = 5;
	public enum Sort { DATE, VIEWS, BOOKMARKS, POSTS }
	public enum Period { ALL, DAY, WEEK, MONTH, CUSTOM }

	public static final ArhivachQuery DEFAULT = new ArhivachQuery(List.of(), Sort.DATE, Period.ALL, null, null);

	public ArhivachQuery {
		tags = List.copyOf(tags);
		HashSet<String> ids = new HashSet<>();
		if (tags.size() > MAX_TAGS) throw new IllegalArgumentException("Too many tags");
		for (var tag : tags) {
			if (tag.id() == null || !tag.id().matches("[0-9]+") || !ids.add(tag.id()) || tag.title() == null) {
				throw new IllegalArgumentException("Invalid tag");
			}
		}
		if (period != Period.CUSTOM) { from = null; to = null; }
	}

	public boolean isDefault() { return equals(DEFAULT); }

	/** Tag ordering and refreshed labels only change the presentation, not the matching archives. */
	public boolean sameRequest(ArhivachQuery other) {
		return sort == other.sort && period == other.period
				&& java.util.Objects.equals(from, other.from) && java.util.Objects.equals(to, other.to)
				&& tags.stream().map(ArhivachChanPerformer.Tag::id).collect(java.util.stream.Collectors.toSet())
						.equals(other.tags.stream().map(ArhivachChanPerformer.Tag::id).collect(java.util.stream.Collectors.toSet()));
	}

	public ArhivachQuery withTags(List<ArhivachChanPerformer.Tag> tags) {
		return new ArhivachQuery(tags, sort, period, from, to);
	}

	public ArhivachQuery withSort(Sort sort) {
		return new ArhivachQuery(tags, sort, period, from, to);
	}

	public ArhivachQuery withPeriod(Period period, String from, String to) {
		return new ArhivachQuery(tags, sort, period, from, to);
	}

	public Bundle toBundle() {
		Bundle bundle = new Bundle();
		ArrayList<String> ids = new ArrayList<>(), titles = new ArrayList<>();
		for (var tag : tags) { ids.add(tag.id()); titles.add(tag.title()); }
		bundle.putStringArrayList("ids", ids);
		bundle.putStringArrayList("titles", titles);
		bundle.putString("sort", sort.name());
		bundle.putString("period", period.name());
		bundle.putString("from", from);
		bundle.putString("to", to);
		return bundle;
	}

	public static ArhivachQuery fromBundle(Bundle bundle) {
		if (bundle == null) return DEFAULT;
		ArrayList<String> ids = bundle.getStringArrayList("ids"), titles = bundle.getStringArrayList("titles");
		ArrayList<ArhivachChanPerformer.Tag> tags = new ArrayList<>();
		if (ids != null && titles != null && ids.size() == titles.size()) {
			for (int i = 0; i < ids.size(); i++) tags.add(new ArhivachChanPerformer.Tag(ids.get(i), titles.get(i)));
		}
		try {
			ArhivachQuery query = new ArhivachQuery(tags, Sort.valueOf(bundle.getString("sort", Sort.DATE.name())),
					Period.valueOf(bundle.getString("period", Period.ALL.name())),
					bundle.getString("from"), bundle.getString("to"));
			if (query.period() == Period.CUSTOM) {
				LocalDate.parse(query.from());
				LocalDate.parse(query.to());
			}
			return query;
		} catch (IllegalArgumentException | java.time.DateTimeException | NullPointerException e) {
			return DEFAULT;
		}
	}
}
