// Tells tools/helper_jobs.py what is really in the box and what has really been sent, so that a job is judged by that
// and not by what the helper says. It also does what she might do by hand, when the job asks for it.
const tell = (kind, text) => fetch('/really', { method: 'POST', body: JSON.stringify({ kind, text }) }).catch(() => {})

function watch(box, send) {
  let last = ''
  setInterval(() => {
    if (box.isConnected && box.value !== last) { last = box.value; tell('box', last) }
  }, 200)
  setInterval(async () => {
    const what = await fetch('/do').then(r => r.text()).catch(() => '')
    if (what === 'press send') send.click()
    if (what === 'end') { box.focus(); box.setSelectionRange(box.value.length, box.value.length) }
    if (what === 'all') { box.focus(); box.select() }
  }, 700)
}
