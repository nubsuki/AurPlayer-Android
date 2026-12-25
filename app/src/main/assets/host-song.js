// Reads what the host plays, for the guests. See `ListenAlong.kt`.
(() => {
  const player = document.getElementById("movie_player");
  const video = document.querySelector("video");
  const data = player?.getVideoData?.();
  if (!video || !data?.video_id) return null;
  if (player.classList.contains("ad-showing")) return "ad";
  return {
    id: data.video_id,
    title: data.title,
    artist: data.author,
    playing: !video.paused,
    position: video.currentTime,
    duration: Number.isFinite(video.duration) ? video.duration : 0,
  };
})()
