//! One reviewed host stage. Never instantiate from a page or deserialize grants.
//! The authenticated port owns durable reservations, deduplication and expiry.
//! An uncertain write consumes its local opportunity even if the reply is lost.
use harw_app_adapter::{
    Dialect, Error,
    private_job::{Digest, Evidence, JobPlan, JobRef, PieceReceipt, Role, StageRequest, StageResult},
    translation::{Control, FunctionRequest, JobReceipt, JobState, Scope, Stage, TranslationJobPort},
};

pub struct BrowserStage<'a> {
    port: &'a dyn TranslationJobPort,
    plan: &'a JobPlan,
    request: StageRequest,
    expected: FunctionRequest,
    last: Option<JobReceipt>,
    submit_available: bool,
    awaiting_observation: bool,
}

impl<'a> BrowserStage<'a> {
    /// The host must authenticate both representations of the operation.
    /// Structural IDs are opaque and are never inferred from a browser URL.
    pub fn bind(port: &'a dyn TranslationJobPort, plan: &'a JobPlan, job: JobRef,
                request: StageRequest, expected: FunctionRequest, epoch: u64,
                now: u64, evidence: Evidence) -> Result<Self, Error> {
        plan.check_stage(&request, job, epoch, now, evidence)?;
        expected.validate()?;
        let p = expected.piece;
        let Scope::Browser { edition, .. } = p.scope else { return Err(Error::Denied) };
        let stage = match request.role {
            Role::Retrieve => Stage::Context,
            Role::ResolveTerms => Stage::Terms,
            Role::Translate => Stage::Translate,
            Role::ExtractRelations => Stage::Relations,
            Role::VerifySeam => Stage::Verify,
        };
        if p.source.dialect != Dialect::Browser || p.source.revision != request.piece_ref.source_revision
            || edition != request.piece_ref.edition_or_work || p.projection_permit_ref != request.permit_ref
            || expected.job != job.job || expected.stage != stage
            || expected.attempt != request.budget_reservation.attempt {
            return Err(Error::Stale);
        }
        Ok(Self { port, plan, request, expected, last: None,
            submit_available: true, awaiting_observation: false })
    }

    pub fn submit_once(&mut self, live: JobRef, epoch: u64, now: u64, evidence: Evidence)
        -> Result<StageResult, Error> {
        if !self.submit_available { return Err(Error::Conflict); }
        self.submit_available = false;
        self.plan.check_stage(&self.request, live, epoch, now, evidence)?;
        self.awaiting_observation = true;
        let result = self.port.submit_reviewed(self.plan, self.request)?;
        result.validate(&self.request)?;
        Ok(result)
    }

    fn accept(&mut self, next: JobReceipt) -> Result<JobReceipt, Error> {
        next.check(&self.expected, self.last.map_or(0, |r| r.sequence))?;
        if let Some(old) = self.last {
            if old.total_pieces != next.total_pieces || old.completed_pieces > next.completed_pieces
                || matches!(old.state, JobState::Cancelled | JobState::Failed | JobState::Committed) {
                return Err(Error::Stale);
            }
        }
        if next.usage_tokens.is_some_and(|used| used > self.expected.budget.max_tokens) {
            return Err(Error::Denied);
        }
        self.last = Some(next);
        self.awaiting_observation = false;
        Ok(next)
    }

    pub fn observe(&mut self) -> Result<JobReceipt, Error> {
        self.submit_available = false;
        self.awaiting_observation = true;
        let next = self.port.observe(self.request.job_ref, self.last.map_or(0, |r| r.sequence))?;
        self.accept(next)
    }

    pub fn control(&mut self, command: Control) -> Result<JobReceipt, Error> {
        let current = self.last.ok_or(Error::Stale)?;
        if self.awaiting_observation || !current.permits_control(command) { return Err(Error::Denied); }
        self.awaiting_observation = true;
        let next = self.port.control(self.request.job_ref, current.sequence, command)?;
        self.accept(next)
    }

    /// A checked receipt is not permission to reveal a result or mark a chapter read.
    pub fn committed(&mut self, projection: Digest) -> Result<Option<PieceReceipt>, Error> {
        self.submit_available = false;
        if self.request.role != Role::Translate || projection == [0; 32] { return Err(Error::Denied); }
        let receipt = self.port.committed_piece(self.request.job_ref, self.request.piece_ref)?;
        if let Some(value) = receipt.as_ref() { value.check_commit(&self.request, projection)?; }
        Ok(receipt)
    }
}
