package com.mishiranu.dashchan.util;

import android.content.Context;
import androidx.core.app.LocaleManagerCompat;
import com.mishiranu.dashchan.content.Preferences;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

public class PostDateFormatter {
	private final String instance;
	private final DateFormat dateFormat;
	private final DateFormat dateFormatLong;
	private final DateFormat timeFormat;
	private final boolean alwaysShowYear;

	public PostDateFormatter(Context context) {
		this(context, false);
	}

	public PostDateFormatter(Context context, boolean alwaysShowYear) {
		Preferences.DisplayDateFormat format = Preferences.getDisplayDateFormat();
		Locale locale = getDateLocale(context, format);
		String shortDateFormat = format == Preferences.DisplayDateFormat.SYSTEM
				? android.text.format.DateFormat.getBestDateTimePattern(locale, "Md") : format.shortPattern;
		String timeFormat = android.text.format.DateFormat.is24HourFormat(context) ? "HH:mm:ss" : "hh:mm:ss aa";
		this.instance = format.value + ":" + locale.toLanguageTag() + ":" + timeFormat + ":" + alwaysShowYear;
		this.dateFormat = new SimpleDateFormat(shortDateFormat, locale);
		this.dateFormatLong = createDateFormat(format, locale);
		this.timeFormat = new SimpleDateFormat(timeFormat, Locale.US);
		this.alwaysShowYear = alwaysShowYear;
	}

	public static DateFormat createDateFormat(Context context) {
		Preferences.DisplayDateFormat format = Preferences.getDisplayDateFormat();
		return createDateFormat(format, getDateLocale(context, format));
	}

	private static Locale getDateLocale(Context context, Preferences.DisplayDateFormat format) {
		if (format != Preferences.DisplayDateFormat.SYSTEM) return Locale.US;
		Locale locale = LocaleManagerCompat.getSystemLocales(context).get(0);
		return locale != null ? locale : Locale.getDefault();
	}

	private static DateFormat createDateFormat(Preferences.DisplayDateFormat format, Locale locale) {
		return format == Preferences.DisplayDateFormat.SYSTEM ? DateFormat.getDateInstance(DateFormat.SHORT, locale)
				: new SimpleDateFormat(format.pattern, locale);
	}

	public String formatDate(long timestamp) {
		Calendar calendar = Calendar.getInstance();
		int year = calendar.get(Calendar.YEAR);
		calendar.setTimeInMillis(timestamp);
		return (alwaysShowYear || calendar.get(Calendar.YEAR) != year ? dateFormatLong : dateFormat).format(timestamp);
	}

	public String formatDateTime(long timestamp) {
		Calendar calendar = Calendar.getInstance();
		int year = calendar.get(Calendar.YEAR);
		calendar.setTimeInMillis(timestamp);
		return (alwaysShowYear || calendar.get(Calendar.YEAR) != year ? dateFormatLong : dateFormat).format(timestamp)
				+ " " + timeFormat.format(timestamp);
	}

	public Holder formatDateTime(long timestamp, Holder holder) {
		if (holder != null && holder.instance.equals(instance)) {
			return holder;
		}
		return new Holder(formatDateTime(timestamp), instance);
	}

	public static class Holder {
		public final String text;
		private final String instance;

		private Holder(String text, String instance) {
			this.text = text;
			this.instance = instance;
		}
	}
}
