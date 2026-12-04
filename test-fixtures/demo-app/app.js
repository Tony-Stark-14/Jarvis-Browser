const status = document.querySelector('#status');
let clicks = Number(localStorage.getItem('clicks') || 0);
function render() { status.textContent = 'Bundled JavaScript works. Saved count: ' + clicks; }
document.querySelector('#count').addEventListener('click', () => {
    clicks += 1;
    localStorage.setItem('clicks', String(clicks));
    render();
});
render();
