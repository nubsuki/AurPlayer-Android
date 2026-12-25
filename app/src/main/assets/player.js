// Runs on YouTube Music and tells the app what is playing.
(() => {
  if (window !== top) return;
  let last;

  const report = (always) => {
    const video = document.querySelector("video");
    const data = document.getElementById("movie_player")?.getVideoData?.();
    if (!video || !data?.video_id) return;

    const song = {
      id: data.video_id,
      title: data.title,
      artist: data.author,
      playing: !video.paused,
      // Live streams have no end.
      duration: Number.isFinite(video.duration) ? video.duration : 0,
    };
    const json = JSON.stringify(song);
    if (!always && json === last) return;
    last = json;
    aurplayerPlayer.postMessage(JSON.stringify({ ...song, position: video.currentTime }));
  };

  // Waits a moment, because a new song pauses the player for an instant.
  let timer;
  const reportSoon = () => {
    clearTimeout(timer);
    timer = setTimeout(report, 300, true);
  };
  for (const event of ["play", "pause", "seeked", "durationchange"]) {
    document.addEventListener(event, reportSoon, true);
  }
  // The title can change later than the song.
  setInterval(report, 2000);
})();
