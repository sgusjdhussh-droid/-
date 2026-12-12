import { Trainer } from './gestures.mjs';
import { HandLandmarker, FilesetResolver } from './vision.mjs';

// No network uploads. MediaPipe and the model are served locally; only points reach the UI.
export function create(config, show, ended) {
  let engine = new Trainer(config);
  function configure(settings) {
    engine = new Trainer(settings);
  }
  const video = document.createElement('video');
  video.playsInline = true;
  video.muted = true;
  let stream, detector, request, closed = false, previous = -1, last = -100;
  const local = name => new URL(name, import.meta.url).href;
  function loop(now) {
    if (closed) return;
    try {
      if (now - last >= 65 && video.readyState >= 2 && video.currentTime !== previous) {
        previous = video.currentTime;
        last = now;
        const detection = detector.detectForVideo(video, now);
        // The unmirrored browser video needs the opposite handedness for selfie view.
        const hands = detection.landmarks.map((points,i) => ({
          right: detection.handedness[i][0].categoryName === 'Left',
          points: points.map(p => [1-p.x, p.y])
        }));
        show(engine.read(hands,video.videoWidth,video.videoHeight,now));
      }
      if (!closed) request = requestAnimationFrame(loop);
    } catch (error) {
      console.error('Camera tracker stopped:',error.name);
      ended();
    }
  }
  function close() {
    closed = true;
    cancelAnimationFrame(request);
    if (stream) stream.getTracks().forEach(track => { track.onended = null; track.stop(); });
    video.srcObject = null;
    if (detector) detector.close();
    detector = null;
  }
  async function open(loading) {
    stream = await navigator.mediaDevices.getUserMedia({
      video:{facingMode:'user',width:{ideal:640},height:{ideal:480},frameRate:{ideal:20,max:30}}, audio:false
    });
    if (closed) return close();
    stream.getVideoTracks()[0].onended = ended;
    video.srcObject = stream;
    await video.play();
    if (closed) return;
    loading();
    const files = await FilesetResolver.forVisionTasks(local('wasm'));
    if (closed) return;
    detector = await HandLandmarker.createFromOptions(files,{
      runningMode:'VIDEO', numHands:2, minHandDetectionConfidence:.58, minHandPresenceConfidence:.65,
      baseOptions:{modelAssetPath:local('hand_landmarker.task'),delegate:'CPU'}
    });
    if (closed) return close();
    request = requestAnimationFrame(loop);
  }
  return {open, close, configure};
}
