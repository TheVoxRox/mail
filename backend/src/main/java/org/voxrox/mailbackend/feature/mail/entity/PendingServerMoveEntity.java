package org.voxrox.mailbackend.feature.mail.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

/**
 * A move or delete of one message that the server has not carried out yet
 * (#1063). The user's action deletes the message row first, so this names the
 * message the way the server does: the folder it was in, the UIDVALIDITY its
 * UID was given under, and the UID.
 *
 * <p>
 * Written only by {@code PendingServerMoveRepository.record}, in the
 * transaction that deletes the message row, and changed only by that
 * repository's bulk updates. A null {@code targetFolder} is a delete inside the
 * trash, which expunges instead of moving.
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

    /** For tests: the target's state the first COPY recorded. */
    public PendingServerMoveEntity withCopyTarget(long uidValidity, long uidNext) {
        this.copyUidValidity = uidValidity;
        this.copyUidNext = uidNext;
        return this;
    }
}
