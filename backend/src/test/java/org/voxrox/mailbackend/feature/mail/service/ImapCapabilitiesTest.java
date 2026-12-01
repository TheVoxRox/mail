package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import jakarta.mail.Folder;
import jakarta.mail.Store;

import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.IMAPStore;
import org.eclipse.angus.mail.imap.protocol.IMAPProtocol;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class ImapCapabilitiesTest {

    @Test
    @DisplayName("Non-IMAP store -> no capability")
    void nonImapStore() throws Exception {
        Store store = mock(Store.class);

        ImapCapabilities caps = ImapCapabilities.probe(store);

        assertThat(caps.hasCondstore()).isFalse();
        assertThat(caps.hasQresync()).isFalse();
    }

    @Test
    @DisplayName("Server with no capability -> fallback path")
    void noCapabilities() throws Exception {
        IMAPStore store = mock(IMAPStore.class);
        when(store.hasCapability("CONDSTORE")).thenReturn(false);
        when(store.hasCapability("QRESYNC")).thenReturn(false);

        ImapCapabilities caps = ImapCapabilities.probe(store);

        assertThat(caps.hasCondstore()).isFalse();
        assertThat(caps.hasQresync()).isFalse();
    }

    @Test
    @DisplayName("CONDSTORE only (no QRESYNC) -> flag sync via CHANGEDSINCE, cleanup via UID enumeration")
    void condstoreOnly() throws Exception {
        IMAPStore store = mock(IMAPStore.class);
        when(store.hasCapability("CONDSTORE")).thenReturn(true);
        when(store.hasCapability("QRESYNC")).thenReturn(false);

        ImapCapabilities caps = ImapCapabilities.probe(store);

        assertThat(caps.hasCondstore()).isTrue();
        assertThat(caps.hasQresync()).isFalse();
    }

    @Test
    @DisplayName("QRESYNC implies CONDSTORE (RFC 7162 §3.2) even without an explicit CONDSTORE flag")
    void qresyncImpliesCondstore() throws Exception {
        IMAPStore store = mock(IMAPStore.class);
        when(store.hasCapability("CONDSTORE")).thenReturn(false);
        when(store.hasCapability("QRESYNC")).thenReturn(true);

        ImapCapabilities caps = ImapCapabilities.probe(store);

        assertThat(caps.hasCondstore()).isTrue();
        assertThat(caps.hasQresync()).isTrue();
    }

    @Test
    @DisplayName("CONDSTORE with ENABLE -> the SELECT can enable CONDSTORE")
    void condstoreWithEnableCanSelectWithCondstore() throws Exception {
        IMAPStore store = mock(IMAPStore.class);
        when(store.hasCapability("CONDSTORE")).thenReturn(true);
        when(store.hasCapability("ENABLE")).thenReturn(true);

        assertThat(ImapCapabilities.probe(store).canSelectWithCondstore()).isTrue();
    }

    /**
     * Angus sends ENABLE before a CONDSTORE SELECT and logs the connection out when
     * the server does not advertise it.
     */
    @Test
    @DisplayName("CONDSTORE without ENABLE -> no CONDSTORE SELECT")
    void condstoreWithoutEnableCannotSelectWithCondstore() throws Exception {
        IMAPStore store = mock(IMAPStore.class);
        when(store.hasCapability("CONDSTORE")).thenReturn(true);
        when(store.hasCapability("ENABLE")).thenReturn(false);

        ImapCapabilities caps = ImapCapabilities.probe(store);

        assertThat(caps.hasCondstore()).isTrue();
        assertThat(caps.canSelectWithCondstore()).isFalse();
    }

    /**
     * QRESYNC implies CONDSTORE for the protocol, not for Angus: its CONDSTORE
     * SELECT checks for the capability by name.
     */
    @Test
    @DisplayName("QRESYNC without an explicit CONDSTORE -> no CONDSTORE SELECT")
    void qresyncAloneCannotSelectWithCondstore() throws Exception {
        IMAPStore store = mock(IMAPStore.class);
        when(store.hasCapability("CONDSTORE")).thenReturn(false);
        when(store.hasCapability("QRESYNC")).thenReturn(true);
        when(store.hasCapability("ENABLE")).thenReturn(true);

        assertThat(ImapCapabilities.probe(store).canSelectWithCondstore()).isFalse();
    }

    @Test
    @DisplayName("CONDSTORE and QRESYNC -> both detected")
    void bothCapabilities() throws Exception {
        IMAPStore store = mock(IMAPStore.class);
        when(store.hasCapability("CONDSTORE")).thenReturn(true);
        when(store.hasCapability("QRESYNC")).thenReturn(true);

        ImapCapabilities caps = ImapCapabilities.probe(store);

        assertThat(caps.hasCondstore()).isTrue();
        assertThat(caps.hasQresync()).isTrue();
    }

    @Nested
    @DisplayName("Asked of an open folder")
    class OfAFolder {

        @Test
        @DisplayName("Non-IMAP folder -> no capability")
        void nonImapFolder() throws Exception {
            ImapCapabilities caps = ImapCapabilities.probe(mock(Folder.class));

            assertThat(caps.hasCondstore()).isFalse();
            assertThat(caps.hasQresync()).isFalse();
            assertThat(caps.canSelectWithCondstore()).isFalse();
        }

        /*
         * The store's connection is the folder's while the folder is open, so asking
         * the store logged a new one in (ImapConnectionReuseGreenMailIT).
         */
        @Test
        @DisplayName("Read off the folder's own connection, never the store's")
        void readOffTheFoldersConnection() throws Exception {
            IMAPStore store = mock(IMAPStore.class);
            IMAPFolder folder = advertising("CONDSTORE", "ENABLE");
            when(folder.getStore()).thenReturn(store);

            ImapCapabilities caps = ImapCapabilities.probe(folder);

            assertThat(caps.hasCondstore()).isTrue();
            assertThat(caps.hasQresync()).isFalse();
            assertThat(caps.canSelectWithCondstore()).isTrue();
            verifyNoInteractions(store);
        }

        @Test
        @DisplayName("QRESYNC alone -> CONDSTORE for the protocol, no CONDSTORE SELECT for Angus")
        void qresyncAlone() throws Exception {
            ImapCapabilities caps = ImapCapabilities.probe(advertising("QRESYNC", "ENABLE"));

            assertThat(caps.hasCondstore()).isTrue();
            assertThat(caps.hasQresync()).isTrue();
            assertThat(caps.canSelectWithCondstore()).isFalse();
        }

        @Test
        @DisplayName("A folder that answers nothing -> no capability")
        void noAnswer() throws Exception {
            ImapCapabilities caps = ImapCapabilities.probe(mock(IMAPFolder.class));

            assertThat(caps.hasCondstore()).isFalse();
            assertThat(caps.canSelectWithCondstore()).isFalse();
        }

        /**
         * An Angus folder whose connection advertises exactly {@code capabilities}: the
         * command handed to {@link IMAPFolder#doCommand} runs against a protocol mock.
         */
        private IMAPFolder advertising(String... capabilities) throws Exception {
            IMAPFolder folder = mock(IMAPFolder.class);
            IMAPProtocol protocol = mock(IMAPProtocol.class);
            List<String> advertised = List.of(capabilities);
            when(protocol.hasCapability(anyString()))
                    .thenAnswer(invocation -> advertised.contains(invocation.<String>getArgument(0)));
            when(folder.doCommand(any())).thenAnswer(
                    invocation -> invocation.<IMAPFolder.ProtocolCommand>getArgument(0).doCommand(protocol));
            return folder;
        }
    }
}
