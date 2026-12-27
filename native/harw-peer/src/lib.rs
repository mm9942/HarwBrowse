//! Browser-side Rust client. No exported JSON command runner or fallback transport.
use harwness_sdk as sdk;
use std::{num::NonZeroU16, path::Path};

pub enum Failure {
    Connection(sdk::SdkError),
    Selection(sdk::UiaProtocolError),
    Submission(sdk::AssistantSubmissionError),
    Checkpoint,
    PinMismatch,
    ReconcileFirst,
}

/// Construct only after verified out-of-band enrollment. Never use webpage input.
pub struct BrowserPeer<J: Journal> {
    journal: J,
    pending: Option<sdk::AssistantSubmitReceipt>,
    client: sdk::AssistantPresentationClient,
    selected: sdk::PersonalUiaSelection,
}

impl<J: Journal> BrowserPeer<J> {
    pub fn from_verified_descriptor(credentials: sdk::NodeCredentials, descriptor: &str,
        enrolled_node: &str, enrolled_key: &[u8], enrolled_onion: &str,
        private_root: &Path, journal: J) -> Result<Self, Failure> {
        // Pins come from the authenticated enrollment store, never the descriptor itself.
        let profile = sdk::ConnectionProfile::from_json(descriptor).map_err(|_| Failure::PinMismatch)?;
        if profile.node_id() != enrolled_node || profile.public_key() != enrolled_key
            || profile.onion_address().as_deref() != Some(enrolled_onion)
            || enrolled_key.is_empty() || enrolled_node.is_empty() || enrolled_onion.is_empty() {
            return Err(Failure::PinMismatch);
        }
        Self::from_enrollment(credentials, &profile, private_root, journal).map_err(Failure::Connection)
    }

    fn from_enrollment(credentials: sdk::NodeCredentials, trusted: &sdk::ConnectionProfile,
                           private_root: &Path, journal: J) -> sdk::Result<Self> {
        let node = sdk::NodeContext::new(credentials, std::slice::from_ref(trusted))?
            .with_onion_storage(private_root.join("state"), private_root.join("cache"));
        let client = node.assistant_presentation(trusted)?;
        Ok(Self { journal, pending: None, client, selected: Default::default() })
    }

    pub async fn discover(&self, request: &sdk::DiscoveryRequest) -> sdk::Result<sdk::DiscoveryPage> {
        self.client.discover(request).await
    }

    pub async fn select(&mut self, chosen: &sdk::AssistantInstanceRef) -> Result<(), Failure> {
        if self.pending.is_some() { return Err(Failure::ReconcileFirst); }
        self.selected.clear();
        let presentation = self.client.presentation(chosen).await.map_err(Failure::Connection)?;
        self.selected.select(presentation).map_err(Failure::Selection)
    }

    pub async fn refresh(&mut self) -> Result<sdk::PersonalUiaUpdate, Failure> {
        if self.pending.is_some() { return Err(Failure::ReconcileFirst); }
        self.client.refresh_selection(&mut self.selected).await.map_err(Failure::Connection)
    }

    pub fn needs_reconciliation(&self) -> bool { self.pending.is_some() }

    /// Read-only query. A stored user message alone does not prove a completed turn.
    pub async fn reconcile(&mut self)
        -> Result<sdk::AssistantSubmitStatus, Failure> {
        let handle = self.pending.as_ref().ok_or(Failure::Checkpoint)?;
        let selected = self.selected.presentation().ok_or(Failure::Checkpoint)?;
        let status = self.client.lookup_submit_receipt(&self.selected, handle)
            .await.map_err(Failure::Connection)?;
        if matches!(&status, sdk::AssistantSubmitStatus::Completed { .. }) {
            self.journal.record_completion(selected, &status)?;
            self.pending = None;
        }
        Ok(status)
    }

    pub async fn recent(&self, limit: NonZeroU16) -> sdk::Result<sdk::AssistantConversationV2Page> {
        let mut stream = self.client.open_conversation_v2(&self.selected).await?;
        stream.page(None, None, limit).await
    }

    pub async fn receipt(&self, receipt: &sdk::AssistantSubmitReceipt)
        -> sdk::Result<sdk::AssistantSubmitStatus> {
        self.client.lookup_submit_receipt(&self.selected, receipt).await
    }

    pub async fn recover(&mut self, receipt: &mut sdk::AssistantSubmitReceipt)
        -> Result<sdk::AssistantSubmitStatus, Failure> {
        if self.pending.is_some() { return Err(Failure::ReconcileFirst); }
        self.client.recover_submit_after_restart(&mut self.selected, receipt).await
            .map_err(Failure::Connection)
    }

    /// A production binding must own an encrypted, owner-scoped journal.
    /// The durable claim survives cancellation or a lost reply. Never retry here.
    pub async fn send(&mut self, text: &str,
        options: sdk::AssistantTurnOptions, stop: &sdk::AssistantSubmitStop)
        -> Result<sdk::AssistantSubmitV2Outcome, Failure> {
        if self.pending.is_some() { return Err(Failure::ReconcileFirst); }
        let selected = self.selected.presentation().ok_or(Failure::ReconcileFirst)?;
        let mut stream = self.client.open_conversation_v2(&self.selected).await.map_err(Failure::Connection)?;
        let intent = stream.prepare_submit(text, options).map_err(Failure::Submission)?;
        let bytes = stream.encode_submit_checkpoint(&intent).map_err(Failure::Connection)?;
        self.journal.reserve_if_clear(selected, &bytes)?;
        // No await between durable reservation and retention of the SDK capability.
        // Cancellation during submit leaves the same handle available for lookup.
        self.pending = Some(intent.receipt_handle());
        let outcome = stream.submit_prepared(intent, stop).await.map_err(Failure::Submission)?;
        if !matches!(&outcome, sdk::AssistantSubmitV2Outcome::RefreshRequired) {
            self.journal.record(selected, &outcome)?;
            self.pending = None;
        }
        Ok(outcome)
    }
}

pub trait Journal {
    fn reserve_if_clear(&mut self, selection: &sdk::AssistantPresentationSnapshot,
        checkpoint: &[u8]) -> Result<(), Failure>;
    /// Both record operations must compare the outstanding reservation and commit
    /// durably before returning success. A failed write must preserve the claim.
    fn record_completion(&mut self, selection: &sdk::AssistantPresentationSnapshot,
        status: &sdk::AssistantSubmitStatus) -> Result<(), Failure>;
    fn record(&mut self, selection: &sdk::AssistantPresentationSnapshot,
        outcome: &sdk::AssistantSubmitV2Outcome) -> Result<(), Failure>;
}

pub mod jobs;

pub mod paired;

pub mod history;
