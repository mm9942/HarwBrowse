//! Read only the approved assistant turn. No generic session or conversation export.
use harw_app_paired_ffi::{ChatPage, RegisteredApp};
use std::sync::Arc;

type Position = (u32, u64, u32);

fn advances(before: Option<Position>, (generation, durable, live): Position) -> bool {
    // PairedChatRead::page accepts (0, 0) only as initial input. Its final
    // text window may carry (0, 1) or a positive durable lower bound.
    // Pass the exact pair back once and let the SDK return ChatPage::End.
    live == u32::from(durable == 0)
        && before.is_none_or(|(g, d, l)| generation == g && l == 0 && durable < d)
}

pub struct ChatHistory {
    app: Arc<RegisteredApp>,
    next: Option<Position>,
    end: bool,
    revoked: bool,
}

impl ChatHistory {
    pub fn new(app: Arc<RegisteredApp>) -> Option<Self> {
        app.responses()?;
        Some(Self { app, next: None, end: false, revoked: false })
    }

    /// First call uses the server-bound upper cursor. Empty text pages may
    /// advance. Never restart from zero after the initial call, even on errors.
    pub async fn older(&mut self) -> ChatPage {
        let Some(handle) = self.app.responses() else {
            self.revoked = true;
            return ChatPage::Revoked;
        };
        if self.revoked { return ChatPage::Revoked; }
        if self.end { return ChatPage::End; }
        let (_,d,l) = self.next.unwrap_or_default();
        let reply = handle.page(d,l).await;
        if self.app.responses().is_none() {
            self.revoked = true;
            return ChatPage::Revoked;
        }
        match &reply {
            ChatPage::Text { generation, durable, live, .. } => {
                if !advances(self.next, (*generation, *durable, *live)) {
                    self.revoked = true;
                    return ChatPage::Revoked;
                }
                self.next = Some((*generation,*durable,*live));
            }
            ChatPage::End => self.end = true,
            ChatPage::Revoked => self.revoked = true,
            ChatPage::Unavailable => {}
        }
        reply
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reject_generation_changes_repeated_and_newer_cursors() {
        let previous = Some((5, 8, 0));
        assert!(advances(None, (5, 8, 0)));
        assert!(advances(previous, (5, 3, 0)));
        assert!(!advances(previous, (6, 7, 0)));
        assert!(!advances(previous, (5, 8, 0)));
        assert!(!advances(previous, (5, 9, 0)));
    }

    #[test]
    fn start_is_never_returned_and_terminal_cannot_advance() {
        let terminal = (4, 0, 1);
        assert!(advances(None, terminal));
        assert!(advances(Some((4, 3, 0)), terminal));
        assert!(!advances(Some(terminal), terminal));
        assert!(!advances(Some(terminal), (4, 0, 0)));
        for malformed in [(4, 0, 0), (4, 0, 2), (4, 1, 1), (4, 2, 9)] {
            assert!(!advances(None, malformed));
            assert!(!advances(Some((4, 3, 0)), malformed));
        }
    }
}
