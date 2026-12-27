//! Receives already authorized capability objects from the native session owner.
//! No public constructor from a URL, numeric ID, app flag or credential bytes.
use harw_app_paired_ffi::{ChatResponse, JobPhase, JobResponse, PairedChatMessage, PairedJob, RegisteredApp, JobControl, SlotProjection, PageResult};
use std::sync::Arc;

pub struct ReviewedMessage {
    handle: Arc<PairedChatMessage>,
    text: String,
}

impl ReviewedMessage {
    pub fn review(app: &RegisteredApp, text: String) -> Option<Self> {
        if text.trim().is_empty() || text.len() > 16384 { return None; }
        Some(Self { handle: app.message()?, text })
    }

    pub fn preview(&self) -> &str { &self.text }

    /// Consume exactly the reviewed text. Accepted is a queue position, not an answer.
    pub async fn approve(self) -> ChatResponse {
        self.handle.submit_text_once(self.text).await
    }
}

pub struct ReviewedChapter {
    handle: Arc<PairedJob>,
    can_submit: bool,
    last: Option<(u64, u8)>,
    current_status: bool,
    completed: bool,
    last_control: Option<u64>,
    commitment: Option<(u64,[u8;32])>,
    slot: Option<std::num::NonZeroU64>,
    page: Option<PageIdentity>,
}

fn accepts_status(last: Option<(u64, u8)>, revision: u64, current: u8) -> bool {
    match last {
        None => true,
        Some((previous, tag)) => revision >= previous &&
            (tag == current || (revision > previous && !matches!(tag, 3 | 5 | 6))),
    }
}

fn can_change(phase: u8, revision: u64, last_control: Option<u64>) -> bool {
    matches!(phase, 0 | 1 | 2 | 4) && revision > 0 && revision < u64::MAX &&
        last_control.is_none_or(|last| revision > last)
}

fn phase_tag(phase: &JobPhase) -> u8 {
    match phase {
        JobPhase::Pending => 0, JobPhase::Ready => 1, JobPhase::Running => 2,
        JobPhase::Completed => 3, JobPhase::Blocked => 4, JobPhase::Failed => 5,
        JobPhase::Cancelled => 6,
    }
}

impl ReviewedChapter {
    /// The mobile owner performs lookup vs restore after verifying issuer evidence.
    /// Only first issuance may retain a matching in-memory compiler slot.
    pub fn first_issue(app: &RegisteredApp, reviewed_slot: std::num::NonZeroU64) -> Option<Self> {
        let mut chapter = Self::observe_only(app)?;
        chapter.can_submit = true;
        chapter.slot = Some(reviewed_slot);
        Some(chapter)
    }

    /// The caller supplies the approved compiler snapshot from the native
    /// registration owner. The SDK independently checks the authenticated
    /// PageApproval on submit and resolve. Never derive these from a reply.
    pub fn first_page(app: &RegisteredApp, document: u64, revision: u64,
                      ids: &[u64]) -> Option<Self> {
        let page = PageIdentity::reviewed(document, revision, ids)?;
        let mut chapter = Self::observe_only(app)?;
        chapter.page = Some(page);
        chapter.can_submit = true;
        Some(chapter)
    }

    fn live_target(&self) -> bool {
        self.slot.is_some() != self.page.is_some()
    }

    /// No mutation, control replay or DOM delivery from a pre-restart approval.
    pub fn observe_only(app: &RegisteredApp) -> Option<Self> {
        Some(Self { handle: app.job()?, can_submit: false, last: None,
            current_status: false, completed: false, last_control: None, commitment: None, slot: None, page: None })
    }

    fn observe(&mut self, response: JobResponse) -> JobResponse {
        self.current_status = false;
        self.completed = false;
        self.commitment = None;
        if matches!(&response, JobResponse::Revoked | JobResponse::Denied) {
            self.slot = None;
            self.page = None;
        }
        if let JobResponse::Status { phase, revision } = &response {
            let current = phase_tag(phase);
            if !accepts_status(self.last, *revision, current) {
                return JobResponse::Stale;
            }
            self.last = Some((*revision, current));
            self.current_status = true;
            self.completed = matches!(phase, JobPhase::Completed);
        }
        response
    }

    pub async fn approve_once(&mut self) -> JobResponse {
        if !std::mem::take(&mut self.can_submit) { return JobResponse::AckUnknown; }
        let response = self.handle.submit_once().await;
        self.observe(response)
    }

    pub async fn status(&mut self) -> JobResponse {
        self.can_submit = false;
        self.current_status = false;
        self.completed = false;
        self.commitment = None;
        let response = self.handle.status().await;
        self.observe(response)
    }

    /// A commitment is never an article result, a DOM grant or a read frontier.
    pub async fn commitment(&mut self) -> JobResponse {
        if !std::mem::take(&mut self.completed) { return JobResponse::Stale; }
        self.current_status = false;
        let response = self.handle.result_commitment().await;
        if let JobResponse::Commitment { epoch, digest } = &response {
            let Ok(bytes) = <[u8;32]>::try_from(digest.as_slice()) else { return JobResponse::Stale; };
            if *epoch == 0 || bytes == [0;32] { return JobResponse::Stale; }
            self.commitment = Some((*epoch,bytes));
        }
        response
    }

    pub fn supports_control(&self) -> bool {
        self.current_status && self.live_target() && !self.completed &&
            self.last.is_some_and(|(revision, phase)| can_change(phase, revision, self.last_control)) &&
            self.handle.supports_control()
    }

    /// The UI must show the corresponding latest status before this call.
    pub async fn control(&mut self, command: JobControl, revision: u64) -> JobResponse {
        let Some((seen,phase)) = self.last else { return JobResponse::Stale; };
        if !self.current_status || !self.live_target() || seen!=revision ||
            !can_change(phase, revision, self.last_control) {
            return JobResponse::Stale;
        }
        let allowed = match &command {
            JobControl::Pause => phase==1 && self.handle.can_control(JobControl::Pause),
            JobControl::Resume => phase==0 && self.handle.can_control(JobControl::Resume),
            JobControl::Cancel => matches!(phase,0|1|2|4) && self.handle.can_control(JobControl::Cancel),
        };
        if !allowed { return JobResponse::Denied; }
        // Burn before the await, including cancellation and dropped acknowledgments.
        self.current_status = false;
        self.last_control = Some(revision);
        let response = self.handle.control(command, revision).await;
        self.observe(response)
    }

    /// Only the same native renderer can request the reviewed slot. It must recheck
    /// document, route, literal and DOM revision again before showing the result.
    pub async fn resolve(&mut self, slot: std::num::NonZeroU64, epoch: u64,
                         digest: [u8;32]) -> SlotProjection {
        if self.page.is_some() || self.slot != Some(slot) || self.commitment != Some((epoch,digest)) {
            return SlotProjection::Stale;
        }
        self.commitment = None;
        self.slot = None;
        let result = self.handle.resolve_slot().await;
        if let SlotProjection::Literal { slot_id, epoch: returned, digest: bytes, .. } = &result {
            if *slot_id != slot.get() || *returned != epoch || bytes.as_slice() != digest.as_slice() {
                return SlotProjection::Invalid;
            }
        }
        result
    }

    /// Called only following the browser's second, fresh original-node probe.
    /// Consume before awaiting. Failed or ambiguous delivery has no text fallback.
    pub async fn resolve_page(&mut self, document: u64, revision: u64, ids: &[u64],
                              epoch: u64, digest: [u8; 32]) -> PageResult {
        let Some(page) = self.page.take() else { return PageResult::Stale; };
        if self.commitment.take() != Some((epoch,digest)) || self.slot.is_some() ||
            !page.matches(document, revision, ids) { return PageResult::Stale; }
        if !self.handle.page_is_current(document, revision, epoch, digest.to_vec()) {
            return PageResult::Stale;
        }
        let result = self.handle.resolve_page().await;
        if let PageResult::Ready { document: doc, revision: rev, epoch: seen, receipt_digest,
                                   result_digest, slots } = &result {
            if (*doc,*rev,*seen) != (document,revision,epoch)
                || receipt_digest.as_slice() != digest.as_slice()
                || result_digest.len()!=32 || result_digest.iter().all(|b| *b == 0)
                || !slots.iter().map(|s| s.id).eq(ids.iter().copied())
                || slots.iter().any(|s| s.text.trim().is_empty() || s.text.len()>4096 ||
                    s.text.chars().any(|c| c.is_control() || matches!(c, '<' | '>' | '@')))
                || slots.iter().map(|s| s.text.len()).sum::<usize>()>10240 {
                return PageResult::Invalid;
            }
            if !self.handle.page_is_current(document, revision, epoch, digest.to_vec()) {
                return PageResult::Stale;
            }
        }
        result
    }
}

struct PageIdentity {
    document: u64,
    revision: u64,
    ids: Vec<u64>,
}

impl PageIdentity {
    fn reviewed(document: u64, revision: u64, ids: &[u64]) -> Option<Self> {
        if document == 0 || revision == 0 || !(1..=64).contains(&ids.len()) ||
            ids.iter().enumerate().any(|(i,id)| *id == 0 || ids[..i].contains(id)) {
            return None;
        }
        Some(Self { document, revision, ids: ids.to_vec() })
    }
    fn matches(&self, document: u64, revision: u64, ids: &[u64]) -> bool {
        document == self.document && revision == self.revision && ids == self.ids.as_slice()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn source_order_and_document_are_immutable() {
        let page = PageIdentity::reviewed(33, 4, &[9, 2]).unwrap();
        assert!(page.matches(33, 4, &[9, 2]));
        assert!(!page.matches(33, 4, &[2, 9]));
        assert!(!page.matches(33, 4, &[9]));
        assert!(!page.matches(34, 4, &[9, 2]));
        assert!(!page.matches(33, 5, &[9, 2]));
        assert!(PageIdentity::reviewed(33, 4, &[9, 9]).is_none());
        assert!(PageIdentity::reviewed(33, 4, &[0]).is_none());
    }

    #[test]
    fn status_cannot_regress_or_change_at_same_revision() {
        assert!(accepts_status(None, 4, 0));
        assert!(!accepts_status(Some((4, 0)), 3, 0));
        assert!(!accepts_status(Some((4, 0)), 4, 1));
        assert!(accepts_status(Some((4, 0)), 4, 0));
        assert!(accepts_status(Some((4, 0)), 5, 1));
    }

    #[test]
    fn controls_expire_at_submission_and_terminal_status() {
        for phase in [0, 1, 2, 4] {
            assert!(can_change(phase, 9, Some(8)));
            assert!(!can_change(phase, 9, Some(9)));
            assert!(!can_change(phase, 8, Some(9)));
            assert!(!can_change(phase, 0, None));
            assert!(!can_change(phase, u64::MAX, None));
        }
        for phase in [3, 5, 6, 7] {
            assert!(!can_change(phase, 9, None));
        }
    }

    #[test]
    fn terminal_phases_do_not_reopen() {
        for phase in [JobPhase::Completed, JobPhase::Cancelled, JobPhase::Failed] {
            let tag = phase_tag(&phase);
            assert!(!accepts_status(Some((8, tag)), 9, phase_tag(&JobPhase::Ready)));
            assert!(accepts_status(Some((8, tag)), 9, tag));
        }
    }
}
