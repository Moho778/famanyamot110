import { MediaSession } from '@jofr/capacitor-media-session';

const start = () => {
  const audio = document.getElementById('player');
  if (!audio || window.__famanMediaSessionReady) return;
  window.__famanMediaSessionReady = true;

  let stopped = true;
  const call = (promise) => Promise.resolve(promise).catch((error) => {
    console.warn('Native media session:', error);
  });
  const title = () => document.getElementById('nowPlaying')?.textContent?.trim() || 'مداحی';
  const artist = () => document.getElementById('playerSubtitle')?.textContent?.trim() || 'فمن یمت';
  const artwork = () => {
    const src = document.getElementById('coverArt')?.src;
    return src || new URL('./brand-art.webp', document.baseURI).href;
  };
  const updateMetadata = () => call(MediaSession.setMetadata({
    title: title(),
    artist: artist(),
    album: 'فمن یمت',
    artwork: [{ src: artwork(), sizes: '512x512', type: artwork().endsWith('.svg') ? 'image/svg+xml' : 'image/webp' }]
  }));
  const updatePosition = () => {
    if (Number.isFinite(audio.duration) && audio.duration > 0) {
      call(MediaSession.setPositionState({
        position: Math.min(audio.currentTime || 0, audio.duration),
        duration: audio.duration,
        playbackRate: audio.playbackRate || 1
      }));
    }
  };
  const updateState = () => call(MediaSession.setPlaybackState({
    playbackState: stopped ? 'none' : (audio.paused ? 'paused' : 'playing')
  }));

  audio.addEventListener('play', () => {
    stopped = false;
    updateMetadata();
    updateState();
    updatePosition();
  });
  audio.addEventListener('playing', () => { updateMetadata(); updateState(); });
  audio.addEventListener('pause', () => { updateState(); updatePosition(); });
  audio.addEventListener('ended', () => {
    stopped = true;
    updateState();
  });
  ['loadedmetadata', 'durationchange', 'seeked', 'ratechange', 'timeupdate'].forEach((event) => {
    audio.addEventListener(event, updatePosition);
  });

  const setAction = (action, handler) => {
    call(MediaSession.setActionHandler({ action }, handler));
  };
  setAction('play', () => {
    stopped = false;
    if (audio.src) audio.play().catch(() => {});
    else if (typeof window.playTrack === 'function') window.playTrack(0);
    updateState();
  });
  setAction('pause', () => audio.pause());
  setAction('previoustrack', () => {
    if (typeof window.previousTrack === 'function') window.previousTrack();
  });
  setAction('nexttrack', () => {
    if (typeof window.nextTrack === 'function') window.nextTrack();
  });
  setAction('seekto', (details) => {
    if (Number.isFinite(details?.seekTime) && Number.isFinite(audio.duration)) {
      audio.currentTime = Math.max(0, Math.min(audio.duration, details.seekTime));
    }
  });
  setAction('seekforward', (details) => {
    audio.currentTime = Math.min(audio.duration || Infinity, audio.currentTime + (details?.seekOffset || 15));
  });
  setAction('seekbackward', (details) => {
    audio.currentTime = Math.max(0, audio.currentTime - (details?.seekOffset || 15));
  });
  setAction('stop', () => {
    stopped = true;
    audio.pause();
    audio.currentTime = 0;
    updateState();
  });
};

if (document.readyState === 'loading') {
  document.addEventListener('DOMContentLoaded', start, { once: true });
} else {
  start();
}
