# Audio is a session, and a Spoken Article is an episode

## Context

Upstream replaced the floating audio player with a Media3 `MiniController` that sits in the
article list's floating-action-button slot. It was built for podcast enclosures: play from the
reader's enclosure card, control from the list, tap the mini player to return to the article.
Upstream has no queue — playing something new replaces what was playing, and no position is kept.

Merging it raised where the player belongs when the audio is a Spoken Article rather than a
podcast, and whether listening is "part of reading" or "a queue".

## Decision

**Audio is a now-playing session, separate from whatever is on screen.** Once started it outlives
the view that started it — the list, other articles, a locked phone — so it behaves like a
podcast however it began. A Spoken Article is treated as one more episode: same controller,
service, notification, and mini player (ADR-0001 already put it on the media pipeline).

- **The mini player stays where upstream put it, in the list.** The reader gets control the way
  a podcast does there: the Listen button becomes play/pause while its own article is the one
  playing. The reader's layout is left as upstream has it.
- **The speed button and playback-error reporting apply to all audio**, podcasts included —
  improvements to upstream's player rather than a parallel one for speech. Errors are a snackbar
  that stays until acted on: Settings for a rejected key, Retry otherwise (issue 03). On a tablet
  only the list pane reports them, so the two panes don't stack the same snackbar.
- **Tapping the media notification opens the article being heard**, through the same deep link
  an article notification uses, landing in that article's feed.

## Consequences

Replacing what is playing still loses its place, for podcasts and Spoken Articles alike. Text
navigation is recoverable — skip ahead by mistake and you scroll back — and audio should be too.
The planned fix is a resume point per article (Passage and offset; cached Passages make resuming
free) rather than a queue manager: it makes replacement harmless now, and a later queue needs
resume points anyway.

Should Listen or Queue ever appear in the article list, an article is marked read when playback
starts, not when it is queued — queued means "I plan to hear this", and an article never played
should not leave Unread.
