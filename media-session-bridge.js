import { Capacitor, registerPlugin } from '@capacitor/core';
import { MediaSession } from '@jofr/capacitor-media-session';

const NativeAudio = registerPlugin('LocalAudioLibrary');

const start = () => {
  const audio = document.getElementById('player');
  if (!audio || window.__famanMediaSessionReady) return;
  window.__famanMediaSessionReady = true;

  const call = (promise) => Promise.resolve(promise).catch((error) => console.warn('Native media session:', error));
  const title = () => document.getElementById('nowPlaying')?.textContent?.trim() || 'مداحی';
  const artist = () => document.getElementById('playerSubtitle')?.textContent?.trim() || 'فمن یمت';
  // Only pass embedded data images to the native plugin. WebView URLs such as
  // https://localhost/... are not fetchable by the plugin's native downloader.
  const artwork = () => {
    const src = document.getElementById('coverArt')?.src || '';
    return src.startsWith('data:image/') ? [{ src, sizes: '512x512', type: src.slice(5, src.indexOf(';')) || 'image/jpeg' }] : undefined;
  };
  const updateMetadata = () => {
    const metadata = { title: title(), artist: artist(), album: 'فمن یمت' };
    const images = artwork();
    if (images?.length) metadata.artwork = images;
    return call(MediaSession.setMetadata(metadata));
  };
  window.famanUpdateMediaSessionMetadata = updateMetadata;
  const updatePosition = () => {
    if (Number.isFinite(audio.duration) && audio.duration > 0) {
      call(MediaSession.setPositionState({ position: Math.min(audio.currentTime || 0, audio.duration), duration: audio.duration, playbackRate: audio.playbackRate || 1 }));
    }
  };
  const updateState = (state) => call(MediaSession.setPlaybackState({ playbackState: state }));
  audio.addEventListener('play', () => { updateMetadata(); updateState('playing'); updatePosition(); });
  audio.addEventListener('playing', () => { updateMetadata(); updateState('playing'); });
  audio.addEventListener('pause', () => { updateState('paused'); updatePosition(); });
  audio.addEventListener('ended', () => updateState('none'));
  ['loadedmetadata','durationchange','seeked','ratechange','timeupdate'].forEach(event => audio.addEventListener(event, updatePosition));

  const setAction = (action, handler) => call(MediaSession.setActionHandler({ action }, handler));
  setAction('play', () => { if (audio.src) audio.play().catch(() => {}); });
  setAction('pause', () => audio.pause());
  setAction('previoustrack', () => window.previousTrack?.());
  setAction('nexttrack', () => window.nextTrack?.());
  setAction('seekto', details => { if (Number.isFinite(details?.seekTime) && Number.isFinite(audio.duration)) audio.currentTime = Math.max(0, Math.min(audio.duration, details.seekTime)); });
  setAction('seekforward', details => { audio.currentTime = Math.min(audio.duration || Infinity, audio.currentTime + (details?.seekOffset || 15)); });
  setAction('seekbackward', details => { audio.currentTime = Math.max(0, audio.currentTime - (details?.seekOffset || 15)); });
  setAction('stop', () => { audio.pause(); audio.currentTime = 0; updateState('none'); });

  let scanning = false;
  window.famanPrepareDeviceAudio = async (file) => {
    if (!file?.deviceMediaId || file.localUrl) return;
    if (!Capacitor.isNativePlatform()) throw new Error('آماده‌سازی فایل گوشی فقط در نسخهٔ اندروید امکان‌پذیر است.');
    const cached = await NativeAudio.copyToCache({ id: String(file.deviceMediaId), name: file.name || 'audio' });
    if (!cached?.path) throw new Error('فایل از حافظهٔ گوشی خوانده نشد.');
    file.localUrl = Capacitor.convertFileSrc(cached.path);
    if (!file.localUrl) throw new Error('مسیر فایل برای پخش آماده نشد.');
  };
  const artworkCache = new Map();
  window.famanGetDeviceArtwork = async (file) => {
    if (!file?.deviceMediaId || !Capacitor.isNativePlatform()) return '';
    const key = String(file.deviceMediaId);
    if (artworkCache.has(key)) return artworkCache.get(key);
    const result = await NativeAudio.getArtwork({ id: key });
    const url = result?.path ? Capacitor.convertFileSrc(result.path) : '';
    artworkCache.set(key, url);
    return url;
  };
  window.famanScanPhoneAudio = async () => {
    if (scanning) return;
    const button = document.getElementById('scanPhoneAudio');
    const info = document.getElementById('localAudioInfo');
    if (!Capacitor.isNativePlatform()) {
      if (info) info.textContent = 'اسکن خودکار حافظه فقط در نسخهٔ APK اندروید فعال است.';
      return;
    }
    scanning = true;
    if (button) { button.disabled = true; button.textContent = 'در حال اسکن…'; }
    try {
      const result = await NativeAudio.scan();
      const items = result.items || [];
      const scanned = [];
      for (const item of items) {
        scanned.push({
          name: item.name || item.title || 'مداحی',
          title: item.title || item.name || 'مداحی',
          artist: item.artist || '',
          path: null,
          localFile: true,
          localKey: 'device:' + item.id,
          deviceMediaId: String(item.id),
          localUrl: null,
          size: Number(item.size) || 0,
          duration: Number(item.duration) || 0,
          lastModified: Number(item.dateAdded) || 0,
          blob: null,
          localOrder: scanned.length
        });
      }
      const previous = (window.__famanLocalTracksGetter?.() || []);
      for (const file of previous) if (file.localKey?.startsWith('device:') && file.localUrl?.startsWith('blob:')) URL.revokeObjectURL(file.localUrl);
      window.__famanReplaceDeviceTracks?.(scanned);
      if (info) info.textContent = scanned.length + ' فایل صوتی از حافظهٔ گوشی پیدا شد.';
      document.getElementById('count').textContent = (window.__famanLocalTracksGetter?.().length || scanned.length) + ' مداحی';
      window.__famanRenderLocalTracks?.();
    } catch (error) {
      if (info) info.textContent = error?.message || 'اسکن فایل‌های صوتی ناموفق بود.';
    } finally {
      scanning = false;
      if (button) { button.disabled = false; button.textContent = 'اسکن دوبارهٔ گوشی'; }
    }
  };
  document.getElementById('scanPhoneAudio')?.addEventListener('click', () => window.famanScanPhoneAudio());
  const personalDrawer = document.getElementById('personalDrawer');
  if (personalDrawer && typeof MutationObserver !== 'undefined') {
    new MutationObserver(() => {
      if (personalDrawer.classList.contains('open') && Capacitor.isNativePlatform()) window.famanScanPhoneAudio?.();
    }).observe(personalDrawer, { attributes: true, attributeFilter: ['class'] });
  }
  window.addEventListener('load', () => {
    if (Capacitor.isNativePlatform()) setTimeout(() => window.famanScanPhoneAudio?.(), 900);
  }, { once: true });
};

if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start, { once: true });
else start();
