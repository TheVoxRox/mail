package org.voxrox.mailbackend.feature.contact.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import jakarta.mail.internet.InternetAddress;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.contact.entity.CorrespondentEntity;
import org.voxrox.mailbackend.feature.contact.repository.CorrespondentRepository;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.util.AuditLog;
import org.voxrox.mailbackend.util.HeaderAddresses;
import org.voxrox.mailbackend.util.TextFold;

/**
 * Harvests the addresses the account exchanges mail with, and serves them to
 * the compose typeahead.
 *
 * <p>
 * The point is a fresh install: the address book starts empty and only fills by
 * hand or by a vCard import, so without this the typeahead has nothing to offer
 * and the user retypes the same address for the fiftieth time. The data is
 * already there — the app syncs mail, so senders and recipients sit in
 * {@code messages}.
 *
 * <p>
 * Nothing here writes to the address book. {@code correspondent} is a separate,
 * droppable cache; contacts stay hand-curated so labels and merge keep
 * operating on a set the user chose.
 */
@Service
public class CorrespondentService {

    /**
     * Local parts that are machines rather than people. Filtered out of the
     * typeahead by {@code CorrespondentRepository.search} — but only for addresses
     * the user has never written to, because writing to one makes it a real
     * correspondent whatever its local part says.
     *
     * <p>
     * Harvesting stores them anyway. The filter is a display decision and this is a
     * rebuildable cache, so keeping the rows means changing the list later is a
     * one-line edit rather than a forced rebuild.
     */
    public static final Set<String> ROBOT_LOCAL_PARTS = Set.of("no-reply", "noreply", "donotreply", "do-not-reply",
            "bounce", "bounces", "mailer-daemon", "postmaster");

    /**
     * Folder roles the harvest ignores.
     *
     * <p>
     * Trash and Junk are the two places whose whole meaning is "the user did not
     * want this", and Newsletters is bulk mail by definition — collecting from any
     * of them would feed the typeahead exactly what the robot filter exists to keep
     * out. All three are synced, so this list is what actually keeps them out.
     *
     * <p>
     * In practice that leaves Inbox, Sent and Drafts: {@code MailSyncService} syncs
     * one folder per role and only those six roles, so Archive and user-created
     * folders never reach the database at all. They are not listed here because if
     * that ever changes, filed correspondence is exactly what the typeahead should
     * be learning from — the omission is deliberate, not an oversight.
     */
    private static final Set<FolderRole> SKIPPED_ROLES = Set.of(FolderRole.TRASH, FolderRole.JUNK,
            FolderRole.NEWSLETTERS);

    /**
     * Matches the column widths; anything longer is dropped rather than truncated.
     */
    private static final int MAX_EMAIL_LENGTH = 255;
    private static final int MAX_DISPLAY_NAME_LENGTH = 255;

    private final CorrespondentRepository correspondentRepository;

    public CorrespondentService(CorrespondentRepository correspondentRepository) {
        this.correspondentRepository = correspondentRepository;
    }

    /**
     * Records the correspondents of one freshly persisted message.
     *
     * <p>
     * Direction comes from the folder role, which is what makes the sent/received
     * split possible at all: in the user's own Sent and Drafts copies the
     * <em>recipients</em> are the correspondents (the sender is the user), and
     * everywhere else it is the <em>sender</em>.
     *
     * <p>
     * Incoming mail deliberately contributes only its sender. Its To/Cc carry the
     * user's own address plus, on any bulk message, a crowd of strangers who happen
     * to have received the same mail — people the user has never corresponded with.
     * Sent copies have no such problem, so there To, Cc and Bcc all count.
     *
     * <p>
     * Runs inside the caller's transaction (the sync batch, or one backfill batch),
     * and {@code MANDATORY} states that rather than implying the opposite: this
     * method reaches {@link #harvest} through {@code this}, which never passes the
     * Spring proxy, so a plain {@code @Transactional} on the inner call would be
     * inert on this path. Declaring it mandatory makes a caller without a
     * transaction fail at the boundary instead of deep inside the native upsert.
     *
     * <p>
     * Failures are the caller's to handle: this is a cache, and a sync must not
     * fail because a header would not parse — which is why parsing itself never
     * throws.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void harvestFromMessage(MessageEntity message, AccountEntity account, FolderRole role) {
        harvest(account, new HarvestInput(role, message.getReceivedAt(), message.getSender(), message.getRecipientsTo(),
                message.getRecipientsCc(), message.getRecipientsBcc()));
    }

    /**
     * The address headers of one message, decoupled from {@code MessageEntity} so
     * the backfill can feed the same logic from a projection that leaves the
     * {@code @Lob} body in the database.
     */
    public record HarvestInput(FolderRole role, LocalDateTime seenAt, @Nullable String sender,
            @Nullable String recipientsTo, @Nullable String recipientsCc, @Nullable String recipientsBcc) {
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void harvest(AccountEntity account, HarvestInput input) {
        if (SKIPPED_ROLES.contains(input.role())) {
            return;
        }
        boolean outgoing = input.role() == FolderRole.SENT || input.role() == FolderRole.DRAFTS;
        List<HarvestedAddress> addresses = outgoing
                ? parseAll(input.recipientsTo(), input.recipientsCc(), input.recipientsBcc())
                : parseSender(input.sender());
        if (addresses.isEmpty()) {
            return;
        }

        String ownEmail = normalizeEmail(account.getEmail());
        for (HarvestedAddress address : addresses) {
            if (address.email().equals(ownEmail)) {
                // Self-addressed copies are noise in a typeahead: the one address
                // the user never needs suggested is their own.
                continue;
            }
            correspondentRepository.upsert(account.getId(), address.email(), address.displayName(),
                    TextFold.key(address.displayName()), outgoing ? 1 : 0, outgoing ? 0 : 1, input.seenAt());
        }
    }

    /**
     * Typeahead lookup. Returns at most {@code limit} harvested addresses ranked by
     * {@code CorrespondentRepository.search}; an empty or blank query yields
     * nothing rather than the whole table. The address is matched by the query
     * lower-cased, the display name by the query folded ({@link TextFold}), the
     * forms the two are stored in.
     */
    @Transactional(readOnly = true)
    public List<CorrespondentEntity> search(Long accountId, String q, int limit) {
        String normalized = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || limit <= 0) {
            return List.of();
        }
        String folded = TextFold.fold(normalized);
        String escapedFold = escapeLikeWildcards(folded.isEmpty() ? normalized : folded);
        return correspondentRepository.search(accountId, escapeLikeWildcards(normalized) + "%", "%" + escapedFold + "%",
                ROBOT_LOCAL_PARTS, limit);
    }

    /**
     * Forgets one harvested address, so the typeahead stops suggesting it.
     *
     * <p>
     * The user's way out of a suggestion they do not want: deleting the mail cannot
     * do it, because a message row also leaves the database when it is moved to a
     * folder the sync does not mirror or falls out of the local window, and neither
     * of those says anything about the person. Outlook semantics: the address comes
     * back with the next message exchanged with it, since the harvest records that
     * sighting like any other.
     *
     * <p>
     * One way it comes back early, accepted: forgetting the account's last
     * harvested address leaves its cache empty, and the startup backfill, which
     * runs for an account with an empty cache, harvests the stored mail again, this
     * address included. It takes forgetting every correspondent of the account, and
     * the alternative was a table of forgotten addresses for the backfill to skip.
     *
     * <p>
     * Idempotent: an id that names no row is no error, because the row it named is
     * gone either way.
     */
    @Transactional
    public void forget(Long historyId) {
        int removed = correspondentRepository.deleteOne(historyId);
        AuditLog.success("correspondent_forget", ContactService.AUDIT_ACTOR,
                "history_id=" + historyId + " removed=" + removed);
    }

    /**
     * Neutralizes the LIKE wildcards in a user-typed query. Without this a query
     * containing {@code %} matches everything and {@code _} matches any character —
     * the pattern is built from whatever the user typed into the address field.
     * Pairs with the {@code ESCAPE '\'} clause in the query.
     */
    public static String escapeLikeWildcards(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    static String normalizeEmail(String raw) {
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Parses several address header fields into one deduplicated list, first
     * sighting of an address winning. Deduplication matters because To and Cc of
     * the same message routinely repeat an address, and each duplicate would
     * otherwise count as a separate sighting and inflate the ranking.
     */
    private static List<HarvestedAddress> parseAll(@Nullable String... rawFields) {
        Map<String, HarvestedAddress> byEmail = new LinkedHashMap<>();
        for (String raw : rawFields) {
            for (HarvestedAddress parsed : parseField(raw)) {
                byEmail.putIfAbsent(parsed.email(), parsed);
            }
        }
        return List.copyOf(byEmail.values());
    }

    /**
     * Extracts the complete addresses from one raw header field.
     *
     * <p>
     * Tokenizing is {@link HeaderAddresses#parseValidTokens}, shared with
     * {@code MimeMessageBuilder} so the send path and the harvest path cannot drift
     * apart on what counts as an address. The harvest's own part is
     * {@link #harvested}.
     */
    private static List<HarvestedAddress> parseField(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        InternetAddress[] tokens = HeaderAddresses.parseValidTokens(raw);
        List<HarvestedAddress> parsed = new ArrayList<>(tokens.length);
        for (InternetAddress token : tokens) {
            HarvestedAddress harvested = harvested(token);
            if (harvested != null) {
                parsed.add(harvested);
            }
        }
        return Collections.unmodifiableList(parsed);
    }

    /**
     * The sender of an incoming message, from its stored label. The label is
     * {@code personal <address>} with the name unquoted, so it is read by
     * {@link HeaderAddresses#parseLabel} rather than tokenized as a header field: a
     * name holding a comma or an address of its own would come out as tokens of its
     * own, and {@code "Alice <a@evil>" <a@real>} put {@code a@evil} into the
     * typeahead under the name Alice (B1-11).
     */
    private static List<HarvestedAddress> parseSender(@Nullable String label) {
        if (label == null || label.isBlank()) {
            return List.of();
        }
        InternetAddress sender = HeaderAddresses.parseLabel(label);
        HarvestedAddress harvested = sender == null ? null : harvested(sender);
        return harvested == null ? List.of() : List.of(harvested);
    }

    /**
     * The harvest's own part of reading an address: normalizing it and deciding
     * what display name is worth keeping; {@code null} for one not worth storing.
     */
    private static @Nullable HarvestedAddress harvested(InternetAddress token) {
        String address = token.getAddress();
        if (address == null || address.isBlank()) {
            return null;
        }
        String email = normalizeEmail(address);
        if (email.length() > MAX_EMAIL_LENGTH) {
            return null;
        }
        return new HarvestedAddress(email, cleanDisplayName(token.getPersonal(), email));
    }

    /**
     * Normalizes the display name, or returns {@code null} when there is nothing
     * worth storing. A name that merely repeats the address adds nothing to a
     * suggestion that already shows the address, and an over-long one is dropped
     * rather than truncated mid-word.
     */
    private static @Nullable String cleanDisplayName(@Nullable String personal, String email) {
        if (personal == null) {
            return null;
        }
        String trimmed = personal.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_DISPLAY_NAME_LENGTH) {
            return null;
        }
        return trimmed.equalsIgnoreCase(email) ? null : trimmed;
    }

    private record HarvestedAddress(String email, @Nullable String displayName) {
    }
}
