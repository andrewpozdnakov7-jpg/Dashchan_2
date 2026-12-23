package com.mishiranu.dashchan.content.model;

import android.net.Uri;
import chan.content.ChanResourceAccess;
import chan.text.JsonSerial;
import chan.text.ParseException;
import chan.util.StringUtils;
import com.mishiranu.dashchan.util.FlagUtils;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

public final class Post implements Comparable<Post> {
	public interface Attachment {
		final class File implements Attachment {
			public final Uri fileUri;
			public final Uri thumbnailUri;
			public final String originalName;

			public final int size;
			public final int width;
			public final int height;
			public final boolean spoiler;

			private File(Uri fileUri, Uri thumbnailUri, String originalName,
					int size, int width, int height, boolean spoiler) {
				this.fileUri = fileUri;
				this.thumbnailUri = thumbnailUri;
				this.originalName = originalName;
				this.size = size;
				this.width = width;
				this.height = height;
				this.spoiler = spoiler;
			}

			public static File createExternal(Uri fileUri, Uri thumbnailUri, String originalName,
					int size, int width, int height, boolean spoiler) {
				if (fileUri != null || thumbnailUri != null) {
					return new File(fileUri, thumbnailUri, StringUtils.emptyIfNull(originalName),
							size, width, height, spoiler);
				} else {
					return null;
				}
			}
		}

		final class Embedded implements Attachment {
			public enum ContentType {AUDIO, VIDEO}

			public final Uri fileUri;
			public final Uri thumbnailUri;
			public final String embeddedType;
			public final ContentType contentType;
			public final boolean canDownload;
			public final String forcedName;

			private Embedded(Uri fileUri, Uri thumbnailUri, String embeddedType, ContentType contentType,
					boolean canDownload, String forcedName) {
				this.fileUri = fileUri;
				this.thumbnailUri = thumbnailUri;
				this.embeddedType = embeddedType;
				this.contentType = contentType;
				this.canDownload = canDownload;
				this.forcedName = forcedName;
			}

			private static boolean validate(boolean throwOnFail,
					Uri fileUri, String embeddedType, ContentType contentType) {
				if (fileUri == null) {
					if (throwOnFail) {
						throw new IllegalArgumentException("fileUri is null");
					} else {
						return false;
					}
				}
				if (StringUtils.isEmpty(embeddedType)) {
					if (throwOnFail) {
						throw new IllegalArgumentException("embeddedType is empty");
					} else {
						return false;
					}
				}
				if (contentType == null) {
					if (throwOnFail) {
						throw new IllegalArgumentException("contentType is null");
					} else {
						return false;
					}
				}
				return true;
			}

			public static Embedded createExternal(boolean throwOnFail, Uri fileUri, Uri thumbnailUri,
					String embeddedType, ContentType contentType, boolean canDownload, String forcedName) {
				if (!validate(throwOnFail, fileUri, embeddedType, contentType)) {
					return null;
				}
				return new Embedded(fileUri, thumbnailUri, StringUtils.emptyIfNull(embeddedType),
						contentType, canDownload, StringUtils.emptyIfNull(forcedName));
			}
		}
	}

	public static final class Icon {
		public final Uri uri;
		public final String title;

		private Icon(Uri uri, String title) {
			// Strip old runtime metadata on deserialization. Authority-less migration is
			// handled separately during content comparison, where the thread owner is known.
			this.uri = ChanResourceAccess.canonicalize(uri);
			this.title = title;
		}

		public static Icon createExternal(Uri uri, String title) {
			if (uri != null && !StringUtils.isEmpty(title)) {
				return new Icon(uri, title);
			} else {
				return null;
			}
		}
	}

	private interface Flags {
		int SAGE = 0x00000001;
		int STICKY = 0x00000002;
		int CLOSED = 0x00000004;
		int ARCHIVED = 0x00000008;
		int CYCLICAL = 0x00000010;
		int POSTER_WARNED = 0x00000020;
		int POSTER_BANNED = 0x00000040;
		int ORIGINAL_POSTER = 0x00000080;
		int DEFAULT_NAME = 0x00000100;
		int BUMP_LIMIT_REACHED = 0x00000200;
		int AI_GENERATED = 0x00000400;
		int DELETABLE = 0x00000800;
		int ARHIVACH_DELETED = 0x00001000;
		int ARHIVACH_HIDDEN_MEDIA = 0x00002000;
	}

	public final PostNumber number;
	public final boolean deleted;
	private final int flags;
	public final long timestamp;
	public final String subject;
	public final String comment;
	public final String commentMarkup;
	public final String name;
	public final String identifier;
	public final String tripcode;
	public final String capcode;
	public final String email;
	public final List<Attachment> attachments;
	public final List<Integer> soyjakPendingMediaPositions;
	public final List<Icon> icons;
	public final Vote vote;
	public final String e444Data;

	public static final class Vote {
		public final int likes;
		public final int dislikes;
		public final int userVote;

		private Vote(int likes, int dislikes, int userVote) {
			this.likes = Math.max(0, likes);
			this.dislikes = Math.max(0, dislikes);
			this.userVote = Math.max(-1, Math.min(1, userVote));
		}

		public static Vote createExternal(int likes, int dislikes) {
			return new Vote(likes, dislikes, 0);
		}

		public static Vote createExternal(int likes, int dislikes, int userVote) {
			return new Vote(likes, dislikes, userVote);
		}
	}

	private Post(PostNumber number, boolean deleted, int flags, long timestamp,
			String subject, String comment, String commentMarkup,
			String name, String identifier, String tripcode, String capcode, String email,
			List<Attachment> attachments, List<Integer> soyjakPendingMediaPositions,
			List<Icon> icons, Vote vote, String e444Data) {
		this.number = number;
		this.deleted = deleted;
		this.flags = flags;
		this.timestamp = timestamp;
		this.subject = subject;
		this.comment = comment;
		this.commentMarkup = commentMarkup;
		this.name = name;
		this.identifier = identifier;
		this.tripcode = tripcode;
		this.capcode = capcode;
		this.email = email;
		this.attachments = attachments;
		this.soyjakPendingMediaPositions = copyPendingMediaPositions(soyjakPendingMediaPositions, attachments.size());
		this.icons = icons;
		this.vote = vote;
		this.e444Data = e444Data;
	}

	private static List<Integer> copyPendingMediaPositions(List<Integer> positions, int attachmentCount) {
		if (positions.isEmpty()) return Collections.emptyList();
		int end = attachmentCount + positions.size();
		int previous = -1;
		for (int position : positions) {
			if (position <= previous || position >= end) return Collections.emptyList();
			previous = position;
		}
		return List.copyOf(positions);
	}

	public boolean isSage() {
		return FlagUtils.get(flags, Flags.SAGE);
	}

	public boolean isSticky() {
		return FlagUtils.get(flags, Flags.STICKY);
	}

	public boolean isClosed() {
		return FlagUtils.get(flags, Flags.CLOSED);
	}

	public boolean isArchived() {
		return FlagUtils.get(flags, Flags.ARCHIVED);
	}

	public boolean isCyclical() {
		return FlagUtils.get(flags, Flags.CYCLICAL);
	}

	public boolean isPosterWarned() {
		return FlagUtils.get(flags, Flags.POSTER_WARNED);
	}

	public boolean isPosterBanned() {
		return FlagUtils.get(flags, Flags.POSTER_BANNED);
	}

	public boolean isOriginalPoster() {
		return FlagUtils.get(flags, Flags.ORIGINAL_POSTER);
	}

	public boolean isDefaultName() {
		return FlagUtils.get(flags, Flags.DEFAULT_NAME);
	}

	public boolean isBumpLimitReached() {
		return FlagUtils.get(flags, Flags.BUMP_LIMIT_REACHED);
	}

	public boolean isAIGenerated() {
		return FlagUtils.get(flags, Flags.AI_GENERATED);
	}

	public boolean isAiGenerated() {
		return isAIGenerated();
	}

	// This is an archive marker, independent of local deletion / cleanup.
	public boolean isArhivachDeleted() {
		return FlagUtils.get(flags, Flags.ARHIVACH_DELETED);
	}

	public boolean hasArhivachHiddenMedia() {
		return FlagUtils.get(flags, Flags.ARHIVACH_HIDDEN_MEDIA);
	}

	public boolean isDeletable() {
		return FlagUtils.get(flags, Flags.DELETABLE);
	}

	@Override
	public int compareTo(Post another) {
		return number.compareTo(another.number);
	}

	/** Applies moderation changes from visible HTML while preserving the cached post and known file metadata. */
	public Post mergeRecoveredSoyjakMedia(Post incoming) {
		if (soyjakPendingMediaPositions.isEmpty() && incoming.soyjakPendingMediaPositions.isEmpty()) return this;
		HashMap<Uri, Attachment.File> knownFiles = new HashMap<>();
		for (Attachment attachment : attachments) {
			if (attachment instanceof Attachment.File file && file.fileUri != null) {
				knownFiles.put(file.fileUri, file);
			}
		}
		ArrayList<Attachment> merged = new ArrayList<>(incoming.attachments.size());
		for (Attachment attachment : incoming.attachments) {
			if (attachment instanceof Attachment.File file && file.fileUri != null) {
				attachment = knownFiles.getOrDefault(file.fileUri, file);
			}
			merged.add(attachment);
		}
		if (attachments.equals(merged) && soyjakPendingMediaPositions.equals(incoming.soyjakPendingMediaPositions)) {
			return this;
		}
		return new Post(number, deleted, flags, timestamp, subject, comment, commentMarkup,
				name, identifier, tripcode, capcode, email, merged, incoming.soyjakPendingMediaPositions,
				icons, vote, e444Data);
	}

	public void serialize(JsonSerial.Writer writer) throws IOException {
		serialize(writer, true, null);
	}

	public boolean isContentEqual(Post another) throws IOException {
		return isContentEqual(another, null);
	}

	public boolean isContentEqual(Post another, String chanName) throws IOException {
		if (another == null) return false;
		try (JsonSerial.Writer writer = JsonSerial.writer();
				JsonSerial.Writer anotherWriter = JsonSerial.writer()) {
			serialize(writer, false, chanName);
			another.serialize(anotherWriter, false, chanName);
			return Arrays.equals(writer.build(), anotherWriter.build());
		}
	}

	/** Diagnostic categories only; callers invoke this after content comparison, during an archive capture. */
	public Set<String> arhivachDifferenceCategories(Post old) {
		Set<String> changed = new LinkedHashSet<>();
		if (!Objects.equals(comment, old.comment)) {
			changed.add("comment_html");
			if (!Objects.equals(StringUtils.clearHtml(comment), StringUtils.clearHtml(old.comment))) changed.add("visible_text");
		}
		if (!Objects.equals(commentMarkup, old.commentMarkup)) changed.add("comment_markup");
		if (!Objects.equals(subject, old.subject)) changed.add("subject");
		if (timestamp != old.timestamp) changed.add("timestamp");
		if (isArhivachDeleted() != old.isArhivachDeleted()) changed.add("archive_deleted");
		if (hasArhivachHiddenMedia() != old.hasArhivachHiddenMedia()) changed.add("archive_hidden_media");
		int ordinaryFlags = ~(Flags.DELETABLE | Flags.ARHIVACH_DELETED | Flags.ARHIVACH_HIDDEN_MEDIA);
		if ((flags & ordinaryFlags) != (old.flags & ordinaryFlags)) changed.add("flags");
		if (!Objects.equals(name, old.name) || !Objects.equals(identifier, old.identifier)
				|| !Objects.equals(tripcode, old.tripcode) || !Objects.equals(capcode, old.capcode)
				|| !Objects.equals(email, old.email)) changed.add("author_fields");
		if (!Objects.equals(e444Data, old.e444Data) || !soyjakPendingMediaPositions.equals(old.soyjakPendingMediaPositions)) {
			changed.add("other_fields");
		}
		if (icons.size() != old.icons.size()) changed.add("icons");
		for (int i = 0; i < Math.min(icons.size(), old.icons.size()); i++) {
			Icon a = icons.get(i), b = old.icons.get(i);
			if (!Objects.equals(a.uri, b.uri) || !Objects.equals(a.title, b.title)) changed.add("icons");
		}
		if (attachments.size() != old.attachments.size()) changed.add("attachment_count");
		if (attachments.size() == old.attachments.size() && attachments.size() > 1) {
			ArrayList<Uri> a = attachmentIdentities(attachments), b = attachmentIdentities(old.attachments);
			if (!a.equals(b)) {
				HashMap<Uri, Integer> counts = new HashMap<>();
				for (Uri uri : a) counts.merge(uri, 1, Integer::sum);
				for (Uri uri : b) counts.merge(uri, -1, Integer::sum);
				if (counts.values().stream().allMatch(count -> count == 0)) changed.add("attachment_order");
			}
		}
		for (int i = 0; i < Math.min(attachments.size(), old.attachments.size()); i++) {
			Attachment a = attachments.get(i), b = old.attachments.get(i);
			if (a instanceof Attachment.File f && b instanceof Attachment.File g) {
				compareDiagnosticUri(changed, "file", f.fileUri, g.fileUri);
				compareDiagnosticUri(changed, "thumbnail", f.thumbnailUri, g.thumbnailUri);
				if (f.size != g.size || f.width != g.width || f.height != g.height || f.spoiler != g.spoiler
						|| !Objects.equals(f.originalName, g.originalName)) changed.add("attachment_properties");
			} else if (a instanceof Attachment.Embedded f && b instanceof Attachment.Embedded g) {
				compareDiagnosticUri(changed, "file", f.fileUri, g.fileUri);
				compareDiagnosticUri(changed, "thumbnail", f.thumbnailUri, g.thumbnailUri);
				if (!Objects.equals(f.embeddedType, g.embeddedType) || f.contentType != g.contentType
						|| f.canDownload != g.canDownload || !Objects.equals(f.forcedName, g.forcedName)) changed.add("attachment_properties");
			} else changed.add("attachment_type");
		}
		if (changed.isEmpty()) changed.add("unclassified");
		return changed;
	}

	private static ArrayList<Uri> attachmentIdentities(List<Attachment> attachments) {
		ArrayList<Uri> uris = new ArrayList<>(attachments.size());
		for (Attachment attachment : attachments) {
			if (attachment instanceof Attachment.File file) uris.add(file.fileUri != null ? file.fileUri : file.thumbnailUri);
			else if (attachment instanceof Attachment.Embedded embedded) uris.add(embedded.fileUri);
		}
		return uris;
	}

	private static void compareDiagnosticUri(Set<String> changed, String kind, Uri a, Uri b) {
		if (Objects.equals(a, b)) return;
		if (a == null || b == null || !Objects.equals(a.getScheme(), b.getScheme())
				|| !Objects.equals(a.getEncodedAuthority(), b.getEncodedAuthority())
				|| !Objects.equals(a.getEncodedPath(), b.getEncodedPath())) changed.add(kind + "_path");
		if (a != null && b != null) {
			if (!Objects.equals(a.getEncodedQuery(), b.getEncodedQuery())) changed.add(kind + "_query");
			if (!Objects.equals(a.getEncodedFragment(), b.getEncodedFragment())) changed.add(kind + "_fragment");
			if (a.isOpaque() || b.isOpaque()) changed.add(kind + "_uri");
		}
	}

	private void serialize(JsonSerial.Writer writer, boolean includeVote, String comparisonChanName) throws IOException {
		writer.startObject();
		writer.name("flags");
		writer.value(includeVote ? flags : FlagUtils.set(flags, Flags.DELETABLE, false));
		writer.name("timestamp");
		writer.value(timestamp);
		if (!subject.isEmpty()) {
			writer.name("subject");
			writer.value(subject);
		}
		if (!comment.isEmpty()) {
			writer.name("comment");
			writer.value(comment);
		}
		if (!commentMarkup.isEmpty()) {
			writer.name("commentMarkup");
			writer.value(commentMarkup);
		}
		if (!name.isEmpty()) {
			writer.name("name");
			writer.value(name);
		}
		if (!identifier.isEmpty()) {
			writer.name("identifier");
			writer.value(identifier);
		}
		if (!tripcode.isEmpty()) {
			writer.name("tripcode");
			writer.value(tripcode);
		}
		if (!capcode.isEmpty()) {
			writer.name("capcode");
			writer.value(capcode);
		}
		if (!email.isEmpty()) {
			writer.name("email");
			writer.value(email);
		}
		if (e444Data != null) {
			writer.name("e444Data");
			writer.value(e444Data);
		}
		if (!soyjakPendingMediaPositions.isEmpty()) {
			writer.name("soyjakPendingMediaPositions");
			writer.startArray();
			for (int position : soyjakPendingMediaPositions) {
				writer.value(position);
			}
			writer.endArray();
		}
		if (!attachments.isEmpty()) {
			writer.name("attachments");
			writer.startArray();
			for (Attachment attachment : attachments) {
				if (attachment instanceof Attachment.File) {
					Attachment.File file = (Attachment.File) attachment;
					writer.startObject();
					writer.name("type");
					writer.value("file");
					if (file.fileUri != null) {
						writer.name("fileUri");
						writer.value(file.fileUri.toString());
					}
					if (file.thumbnailUri != null) {
						writer.name("thumbnailUri");
						writer.value(file.thumbnailUri.toString());
					}
					if (!file.originalName.isEmpty()) {
						writer.name("originalName");
						writer.value(file.originalName);
					}
					writer.name("size");
					writer.value(file.size);
					writer.name("width");
					writer.value(file.width);
					writer.name("height");
					writer.value(file.height);
					writer.name("spoiler");
					writer.value(file.spoiler);
					writer.endObject();
				} else if (attachment instanceof Attachment.Embedded) {
					Attachment.Embedded embedded = (Attachment.Embedded) attachment;
					writer.startObject();
					writer.name("type");
					writer.value("embedded");
					if (embedded.fileUri != null) {
						writer.name("fileUri");
						writer.value(embedded.fileUri.toString());
					}
					if (embedded.thumbnailUri != null) {
						writer.name("thumbnailUri");
						writer.value(embedded.thumbnailUri.toString());
					}
					if (!embedded.embeddedType.isEmpty()) {
						writer.name("embeddedType");
						writer.value(embedded.embeddedType);
					}
					if (embedded.contentType != null) {
						writer.name("contentType");
						writer.value(embedded.contentType.toString());
					}
					writer.name("canDownload");
					writer.value(embedded.canDownload);
					if (!embedded.forcedName.isEmpty()) {
						writer.name("forcedName");
						writer.value(embedded.forcedName);
					}
					writer.endObject();
				}
			}
			writer.endArray();
		}
		if (!icons.isEmpty()) {
			writer.name("icons");
			writer.startArray();
			for (Icon icon : icons) {
				writer.startObject();
				if (icon.uri != null) {
					writer.name("uri");
					writer.value(includeVote ? icon.uri.toString() :
							ChanResourceAccess.normalizeResourceUriForContentComparison(icon.uri, comparisonChanName));
				}
				if (!icon.title.isEmpty()) {
					writer.name("title");
					writer.value(icon.title);
				}
				writer.endObject();
			}
			writer.endArray();
		}
		if (includeVote && vote != null) {
			writer.name("vote");
			writer.startObject();
			writer.name("likes");
			writer.value(vote.likes);
			writer.name("dislikes");
			writer.value(vote.dislikes);
			if (vote.userVote != 0) {
				writer.name("userVote");
				writer.value(vote.userVote);
			}
			writer.endObject();
		}
		writer.endObject();
	}

	public static Post deserialize(PostNumber number, boolean deleted, JsonSerial.Reader reader)
			throws IOException, ParseException {
		int flags = 0;
		long timestamp = 0;
		String subject = "";
		String comment = "";
		String commentMarkup = "";
		String name = "";
		String identifier = "";
		String tripcode = "";
		String capcode = "";
		String email = "";
		List<Attachment> attachments = Collections.emptyList();
		List<Integer> soyjakPendingMediaPositions = Collections.emptyList();
		List<Icon> icons = Collections.emptyList();
		Vote vote = null;
		String e444Data = null;
		reader.startObject();
		while (!reader.endStruct()) {
			switch (reader.nextName()) {
				case "e444Data": {
					e444Data = reader.nextString();
					break;
				}
				case "flags": {
					flags = reader.nextInt();
					break;
				}
				case "timestamp": {
					timestamp = reader.nextLong();
					break;
				}
				case "subject": {
					subject = reader.nextString();
					break;
				}
				case "comment": {
					comment = reader.nextString();
					break;
				}
				case "commentMarkup": {
					commentMarkup = reader.nextString();
					break;
				}
				case "name": {
					name = reader.nextString();
					break;
				}
				case "identifier": {
					identifier = reader.nextString();
					break;
				}
				case "tripcode": {
					tripcode = reader.nextString();
					break;
				}
				case "capcode": {
					capcode = reader.nextString();
					break;
				}
				case "email": {
					email = reader.nextString();
					break;
				}
				case "soyjakPendingMediaPositions": {
					reader.startArray();
					soyjakPendingMediaPositions = new ArrayList<>();
					while (!reader.endStruct()) {
						soyjakPendingMediaPositions.add(reader.nextInt());
					}
					break;
				}
				case "attachments": {
					reader.startArray();
					attachments = new ArrayList<>();
					while (!reader.endStruct()) {
						reader.startObject();
						String type = "";
						Uri fileUri = null;
						Uri thumbnailUri = null;
						String originalName = "";
						int size = 0;
						int width = 0;
						int height = 0;
						boolean spoiler = false;
						String embeddedType = "";
						Attachment.Embedded.ContentType contentType = null;
						boolean canDownload = false;
						String forcedName = "";
						while (!reader.endStruct()) {
							switch (reader.nextName()) {
								case "type": {
									type = reader.nextString();
									break;
								}
								case "fileUri": {
									fileUri = Uri.parse(reader.nextString());
									break;
								}
								case "thumbnailUri": {
									thumbnailUri = Uri.parse(reader.nextString());
									break;
								}
								case "originalName": {
									originalName = reader.nextString();
									break;
								}
								case "size": {
									size = reader.nextInt();
									break;
								}
								case "width": {
									width = reader.nextInt();
									break;
								}
								case "height": {
									height = reader.nextInt();
									break;
								}
								case "spoiler": {
									spoiler = reader.nextBoolean();
									break;
								}
								case "embeddedType": {
									embeddedType = reader.nextString();
									break;
								}
								case "contentType": {
									try {
										contentType = Attachment.Embedded.ContentType.valueOf(reader.nextString());
									} catch (IllegalArgumentException e) {
										// Ignore
									}
									break;
								}
								case "canDownload": {
									canDownload = reader.nextBoolean();
									break;
								}
								case "forcedName": {
									forcedName = reader.nextString();
									break;
								}
								default: {
									reader.skip();
									break;
								}
							}
						}
						if ("file".equals(type)) {
							attachments.add(new Attachment.File(fileUri, thumbnailUri, originalName,
									size, width, height, spoiler));
						} else if ("embedded".equals(type) &&
								Attachment.Embedded.validate(false, fileUri, embeddedType, contentType)) {
							attachments.add(new Attachment.Embedded(fileUri, thumbnailUri,
									embeddedType, contentType, canDownload, forcedName));
						}
					}
					break;
				}
				case "icons": {
					reader.startArray();
					icons = new ArrayList<>();
					while (!reader.endStruct()) {
						reader.startObject();
						Uri uri = null;
						String title = "";
						while (!reader.endStruct()) {
							switch (reader.nextName()) {
								case "uri": {
									uri = Uri.parse(reader.nextString());
									break;
								}
								case "title": {
									title = reader.nextString();
									break;
								}
								default: {
									reader.skip();
									break;
								}
							}
						}
						icons.add(new Icon(uri, title));
					}
					break;
				}
				case "vote": {
					int likes = 0;
					int dislikes = 0;
					int userVote = 0;
					reader.startObject();
					while (!reader.endStruct()) {
						switch (reader.nextName()) {
							case "likes": {
								likes = reader.nextInt();
								break;
							}
							case "dislikes": {
								dislikes = reader.nextInt();
								break;
							}
							case "userVote": {
								userVote = reader.nextInt();
								break;
							}
							default: {
								reader.skip();
								break;
							}
						}
					}
					vote = new Vote(likes, dislikes, userVote);
					break;
				}
				default: {
					reader.skip();
					break;
				}
			}
		}
		return new Post(number, deleted, flags, timestamp, subject, comment, commentMarkup,
				name, identifier, tripcode, capcode, email, attachments, soyjakPendingMediaPositions,
				icons, vote, e444Data);
	}

	public static final class Builder {
		public PostNumber number;
		private int flags;
		public long timestamp;
		public String subject;
		public String comment;
		public String commentMarkup;
		public String name;
		public String identifier;
		public String tripcode;
		public String capcode;
		public String email;
		public List<Attachment> attachments;
		public List<Integer> soyjakPendingMediaPositions = Collections.emptyList();
		public List<Icon> icons;
		public Vote vote;
		public String e444Data;

		public boolean isSage() {
			return FlagUtils.get(flags, Flags.SAGE);
		}

		public void setSage(boolean sage) {
			flags = FlagUtils.set(flags, Flags.SAGE, sage);
		}

		public boolean isSticky() {
			return FlagUtils.get(flags, Flags.STICKY);
		}

		public void setSticky(boolean sticky) {
			flags = FlagUtils.set(flags, Flags.STICKY, sticky);
		}

		public boolean isClosed() {
			return FlagUtils.get(flags, Flags.CLOSED);
		}

		public void setClosed(boolean closed) {
			flags = FlagUtils.set(flags, Flags.CLOSED, closed);
		}

		public boolean isArchived() {
			return FlagUtils.get(flags, Flags.ARCHIVED);
		}

		public void setArchived(boolean archived) {
			flags = FlagUtils.set(flags, Flags.ARCHIVED, archived);
		}

		public boolean isCyclical() {
			return FlagUtils.get(flags, Flags.CYCLICAL);
		}

		public void setCyclical(boolean cyclical) {
			flags = FlagUtils.set(flags, Flags.CYCLICAL, cyclical);
		}

		public boolean isPosterWarned() {
			return FlagUtils.get(flags, Flags.POSTER_WARNED);
		}

		public void setPosterWarned(boolean posterWarned) {
			flags = FlagUtils.set(flags, Flags.POSTER_WARNED, posterWarned);
		}

		public boolean isPosterBanned() {
			return FlagUtils.get(flags, Flags.POSTER_BANNED);
		}

		public void setPosterBanned(boolean posterBanned) {
			flags = FlagUtils.set(flags, Flags.POSTER_BANNED, posterBanned);
		}

		public boolean isOriginalPoster() {
			return FlagUtils.get(flags, Flags.ORIGINAL_POSTER);
		}

		public void setOriginalPoster(boolean originalPoster) {
			flags = FlagUtils.set(flags, Flags.ORIGINAL_POSTER, originalPoster);
		}

		public boolean isDefaultName() {
			return FlagUtils.get(flags, Flags.DEFAULT_NAME);
		}

		public void setDefaultName(boolean defaultName) {
			flags = FlagUtils.set(flags, Flags.DEFAULT_NAME, defaultName);
		}

		public boolean isBumpLimitReached() {
			return FlagUtils.get(flags, Flags.BUMP_LIMIT_REACHED);
		}

		public void setBumpLimitReached(boolean bumpLimitReached) {
			flags = FlagUtils.set(flags, Flags.BUMP_LIMIT_REACHED, bumpLimitReached);
		}

		public boolean isAIGenerated() {
			return FlagUtils.get(flags, Flags.AI_GENERATED);
		}

		public void setAIGenerated(boolean aiGenerated) {
			flags = FlagUtils.set(flags, Flags.AI_GENERATED, aiGenerated);
		}

		public boolean isDeletable() {
			return FlagUtils.get(flags, Flags.DELETABLE);
		}

		public void setArhivachDeleted(boolean hasMedia) {
			flags = FlagUtils.set(flags, Flags.ARHIVACH_DELETED, true);
			flags = FlagUtils.set(flags, Flags.ARHIVACH_HIDDEN_MEDIA, hasMedia);
		}

		public void setDeletable(boolean deletable) {
			flags = FlagUtils.set(flags, Flags.DELETABLE, deletable);
		}

		public Post build(boolean deleted) {
			PostNumber number = this.number;
			if (number == null) {
				throw new IllegalStateException("Post number is null");
			}
			String subject = StringUtils.emptyIfNull(this.subject);
			String comment = StringUtils.emptyIfNull(this.comment);
			String commentMarkup = StringUtils.emptyIfNull(this.commentMarkup);
			String name = StringUtils.emptyIfNull(this.name);
			String identifier = StringUtils.emptyIfNull(this.identifier);
			String tripcode = StringUtils.emptyIfNull(this.tripcode);
			String capcode = StringUtils.emptyIfNull(this.capcode);
			String email = StringUtils.emptyIfNull(this.email);
			List<Attachment> attachments = this.attachments;
			if (attachments == null) {
				attachments = Collections.emptyList();
			}
			List<Icon> icons = this.icons;
			if (icons == null) {
				icons = Collections.emptyList();
			}
			return new Post(number, deleted, flags, timestamp, subject, comment, commentMarkup,
					name, identifier, tripcode, capcode, email, attachments, soyjakPendingMediaPositions,
					icons, vote, e444Data);
		}
	}
}
