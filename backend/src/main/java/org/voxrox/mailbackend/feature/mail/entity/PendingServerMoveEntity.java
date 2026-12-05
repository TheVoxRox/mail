package org.voxrox.mailbackend.feature.mail.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;
import org.voxrox.mailbackend.feature.mail.dto.MessageFlag;

/**
 * A move or delete of one message that the server has not carried out yet
 * (#1063). The user's action deletes the message row first, so this names the
 * message the way the server does: the folder it was in, the UIDVALIDITY its
 * UID was given under, and the UID. It also holds the flags of the message that
 * were still waiting for the server, which the row's deletion took with it.
 *
 * <p>
 * Written only by {@code PendingServerMoveRepository.recordMove} and
 * {@code recordPurge}, in the transaction that deletes the message row, and
 * changed only by that repository's bulk updates. A null {@code targetFolder}
 * is a delete inside the trash (recordPurge), which expunges instead of moving.
 */
@Entity
@Table(name = "pending_server_moves")
public class PendingServerMoveEntity {

    @Id
    private Long id;

    @Column(name = "account_id", nullable = false)
    private Long accountId;

    @Column(name = "folder_name", nullable = false)
    private String folderName;

    @Column(name = "uid_validity", nullable = false)
    private long uidValidity;

    @Column(nullable = false)
    private long uid;

    @Column(name = "target_folder")
    private @Nullable String targetFolder;

    @Column(nullable = false)
    private boolean refused;

    @Column(name = "copy_uid_validity")
    private @Nullable Long copyUidValidity;

    @Column(name = "copy_uid_next")
    private @Nullable Long copyUidNext;

    @Column(name = "waiting_seen")
    private @Nullable Boolean waitingSeen;

    @Column(name = "waiting_flagged")
    private @Nullable Boolean waitingFlagged;

    @Column(name = "waiting_answered")
    private @Nullable Boolean waitingAnswered;

    // @callerless Hibernate instantiates it; rows are inserted natively.
    protected PendingServerMoveEntity() {
    }

    /** For tests that stand in for a row the repository read. */
    public PendingServerMoveEntity(Long id, Long accountId, String folderName, long uidValidity, long uid,
            @Nullable String targetFolder) {
        this.id = id;
        this.accountId = accountId;
        this.folderName = folderName;
        this.uidValidity = uidValidity;
        this.uid = uid;
        this.targetFolder = targetFolder;
    }

    public Long getId() {
        return id;
    }

    public Long getAccountId() {
        return accountId;
    }

    public String getFolderName() {
        return folderName;
    }

    public long getUidValidity() {
        return uidValidity;
    }

    public long getUid() {
        return uid;
    }

    /** Where the message goes; null for a delete inside the trash. */
    public @Nullable String getTargetFolder() {
        return targetFolder;
    }

    public boolean isRefused() {
        return refused;
    }

    public @Nullable Long getCopyUidValidity() {
        return copyUidValidity;
    }

    public @Nullable Long getCopyUidNext() {
        return copyUidNext;
    }

    /**
     * The value the user gave {@code flag} that the server had not stored yet when
     * the user moved the message, or {@code null} when none waited. The flag's mark
     * went with the message row, so this is the only place left that holds it, and
     * the move stores it before it moves the message.
     */
    public @Nullable Boolean waitingFlag(MessageFlag flag) {
        return switch (flag) {
            case SEEN -> waitingSeen;
            case FLAGGED -> waitingFlagged;
            case ANSWERED -> waitingAnswered;
        };
    }

    /** For tests: the target's state the first COPY recorded. */
    public PendingServerMoveEntity withCopyTarget(long uidValidity, long uidNext) {
        this.copyUidValidity = uidValidity;
        this.copyUidNext = uidNext;
        return this;
    }

    /** For tests: the flag values the user's move took from the message row. */
    public PendingServerMoveEntity withWaitingFlags(@Nullable Boolean seen, @Nullable Boolean flagged,
            @Nullable Boolean answered) {
        this.waitingSeen = seen;
        this.waitingFlagged = flagged;
        this.waitingAnswered = answered;
        return this;
    }
}
