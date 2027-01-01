// Lets the app's own pages talk to the app.
// Runs a command, see `runCommand` in the page's activity.
const waiting = new Map();
let lastId = 0;

function invoke(name, args = {}) {
  return new Promise((resolve, reject) => {
    waiting.set(++lastId, { resolve, reject });
    aurplayerApp.postMessage(JSON.stringify({ id: lastId, name, args }));
  });
}

aurplayerApp.onmessage = ({ data }) => {
  const { id, result, error } = JSON.parse(data);
  const { resolve, reject } = waiting.get(id);
  waiting.delete(id);
  if (error === undefined) resolve(result);
  else reject(new Error(error));
};
