// وصال X O — منطق اللعبة + تسجيل الدخول بجوجل (Google Identity Services).
(function () {
  "use strict";

  const boardEl = document.getElementById("board");
  const turnStatusEl = document.getElementById("turnStatus");
  const newGameBtn = document.getElementById("newGameBtn");
  const statWins = document.getElementById("statWins");
  const statDraws = document.getElementById("statDraws");
  const statLosses = document.getElementById("statLosses");
  const leaderboardList = document.getElementById("leaderboardList");
  const googleBtnHolder = document.getElementById("googleBtnHolder");
  const userChip = document.getElementById("userChip");
  const userAvatar = document.getElementById("userAvatar");
  const userName = document.getElementById("userName");
  const userScore = document.getElementById("userScore");
  const logoutBtn = document.getElementById("logoutBtn");
  const signInHint = document.getElementById("signInHint");
  const configWarning = document.getElementById("configWarning");
  const modeButtons = document.querySelectorAll(".mode-btn");

  let mode = "ai"; // 'ai' | 'two'
  let board = Array(9).fill(null);
  let currentPlayer = "X"; // اللاعب الحالي
  let gameOver = false;
  let currentUser = null;

  const WIN_LINES = [
    [0, 1, 2], [3, 4, 5], [6, 7, 8],
    [0, 3, 6], [1, 4, 7], [2, 5, 8],
    [0, 4, 8], [2, 4, 6],
  ];

  // ---------- رسم اللوحة ----------

  function renderBoard() {
    boardEl.innerHTML = "";
    board.forEach((val, idx) => {
      const btn = document.createElement("button");
      btn.className = "cell" + (val === "O" ? " o" : "");
      btn.textContent = val === "X" ? "❌" : val === "O" ? "⭕" : "";
      btn.disabled = Boolean(val) || gameOver;
      btn.addEventListener("click", () => handleCellClick(idx));
      boardEl.appendChild(btn);
    });
  }

  function updateTurnStatus(text) {
    turnStatusEl.textContent = text;
  }

  function checkWinner(b) {
    for (const line of WIN_LINES) {
      const [a, c, d] = line;
      if (b[a] && b[a] === b[c] && b[a] === b[d]) return { winner: b[a], line };
    }
    if (b.every((c) => c)) return { winner: "draw" };
    return null;
  }

  function highlightWin(line) {
    if (!line) return;
    const cells = boardEl.querySelectorAll(".cell");
    line.forEach((i) => cells[i].classList.add("win"));
  }

  // ---------- منطق اللعب ----------

  function handleCellClick(idx) {
    if (gameOver || board[idx]) return;
    playMove(idx, currentPlayer);

    if (mode === "ai" && !gameOver && currentPlayer === "O") {
      setTimeout(aiMove, 350);
    }
  }

  function playMove(idx, player) {
    board[idx] = player;
    renderBoard();
    const result = checkWinner(board);
    if (result) {
      endGame(result);
      return;
    }
    currentPlayer = currentPlayer === "X" ? "O" : "X";
    updateTurnStatus(
      mode === "ai"
        ? currentPlayer === "X" ? "دورك — إنت ❌" : "دور الكمبيوتر ⭕..."
        : `دور ${currentPlayer === "X" ? "اللاعب الأول ❌" : "اللاعب الثاني ⭕"}`
    );
  }

  function aiMove() {
    if (gameOver) return;
    const idx = bestAiMove(board);
    if (idx === -1) return;
    playMove(idx, "O");
  }

  // AI بسيط: يفوز لو قادر، يمنع خسارة لو لازم، وإلا يلعب استراتيجي (ذكاء مناسب للعبة كاجوال).
  function bestAiMove(b) {
    const empty = b.map((v, i) => (v ? -1 : i)).filter((i) => i !== -1);
    if (empty.length === 0) return -1;

    for (const i of empty) {
      const copy = [...b]; copy[i] = "O";
      if (checkWinner(copy)?.winner === "O") return i;
    }
    for (const i of empty) {
      const copy = [...b]; copy[i] = "X";
      if (checkWinner(copy)?.winner === "X") return i;
    }
    if (!b[4]) return 4;
    const corners = [0, 2, 6, 8].filter((i) => !b[i]);
    if (corners.length) return corners[Math.floor(Math.random() * corners.length)];
    return empty[Math.floor(Math.random() * empty.length)];
  }

  function endGame(result) {
    gameOver = true;
    if (result.winner === "draw") {
      updateTurnStatus("تعادل! 🤝");
      submitResult("draw");
    } else {
      highlightWin(result.line);
      if (mode === "ai") {
        if (result.winner === "X") {
          updateTurnStatus("مبروك، كسبت! 🎉");
          submitResult("win");
        } else {
          updateTurnStatus("الكمبيوتر كسب 😅");
          submitResult("lose");
        }
      } else {
        updateTurnStatus(`فاز ${result.winner === "X" ? "اللاعب الأول ❌" : "اللاعب الثاني ⭕"} 🎉`);
        // في وضع لاعبين على نفس الجهاز، نحسب النتيجة بالنسبة للاعب المسجّل دخوله (اللاعب الأول ❌).
        submitResult(result.winner === "X" ? "win" : "lose");
      }
    }
  }

  function resetBoard() {
    board = Array(9).fill(null);
    currentPlayer = "X";
    gameOver = false;
    renderBoard();
    updateTurnStatus(mode === "ai" ? "دورك — إنت ❌" : "دور اللاعب الأول ❌");
  }

  newGameBtn.addEventListener("click", resetBoard);

  modeButtons.forEach((btn) => {
    btn.addEventListener("click", () => {
      modeButtons.forEach((b) => b.classList.remove("active"));
      btn.classList.add("active");
      mode = btn.dataset.mode;
      resetBoard();
    });
  });

  // ---------- تسجيل الدخول بجوجل ----------

  async function loadConfig() {
    const res = await fetch("/api/config");
    const cfg = await res.json();
    if (!cfg.configured) {
      configWarning.classList.remove("hidden");
      signInHint.textContent = "تسجيل الدخول بجوجل لسه مش مفعّل على السيرفر — إنت بتلعب كزائر.";
      return;
    }
    if (window.google && window.google.accounts) {
      google.accounts.id.initialize({
        client_id: cfg.googleClientId,
        callback: onGoogleCredential,
        auto_select: false,
      });
      google.accounts.id.renderButton(googleBtnHolder, {
        theme: "filled_black",
        shape: "pill",
        size: "medium",
        text: "signin_with",
      });
    }
  }

  async function onGoogleCredential(response) {
    try {
      const res = await fetch("/api/auth/google", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ credential: response.credential }),
      });
      const data = await res.json();
      if (!data.ok) {
        alert("تعذّر تسجيل الدخول: " + (data.message || data.error));
        return;
      }
      applyUser(data.user);
      refreshLeaderboard();
    } catch (e) {
      alert("حصل خطأ في تسجيل الدخول — حاول تاني");
    }
  }

  function applyUser(user) {
    currentUser = user;
    googleBtnHolder.classList.add("hidden");
    userChip.classList.remove("hidden");
    userAvatar.src = user.picture || "";
    userName.textContent = user.name || user.email || "لاعبنا";
    userScore.textContent = `${user.score || 0} نقطة`;
    statWins.textContent = user.wins || 0;
    statDraws.textContent = user.draws || 0;
    statLosses.textContent = user.losses || 0;
    signInHint.textContent = "تمام — نقطك بتتحفظ تلقائياً 👍";
  }

  async function checkSession() {
    const res = await fetch("/api/me");
    const data = await res.json();
    if (data.ok && data.user) {
      applyUser(data.user);
    } else {
      googleBtnHolder.classList.remove("hidden");
      userChip.classList.add("hidden");
    }
  }

  logoutBtn.addEventListener("click", async () => {
    await fetch("/api/auth/logout", { method: "POST" });
    currentUser = null;
    userChip.classList.add("hidden");
    googleBtnHolder.classList.remove("hidden");
    signInHint.textContent = "سجّل دخولك بجوجل فوق عشان نقطك تتحفظ في اللوحة 👆";
  });

  async function submitResult(result) {
    if (!currentUser) return; // زائر — مفيش حفظ نقط
    try {
      const res = await fetch("/api/score", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ result }),
      });
      const data = await res.json();
      if (data.ok) {
        currentUser.score = data.stats.score;
        currentUser.wins = data.stats.wins;
        currentUser.draws = data.stats.draws;
        currentUser.losses = data.stats.losses;
        userScore.textContent = `${data.stats.score} نقطة`;
        statWins.textContent = data.stats.wins;
        statDraws.textContent = data.stats.draws;
        statLosses.textContent = data.stats.losses;
        refreshLeaderboard();
      }
    } catch (_e) {
      /* تجاهل أخطاء الشبكة المؤقتة */
    }
  }

  async function refreshLeaderboard() {
    try {
      const res = await fetch("/api/leaderboard");
      const data = await res.json();
      const list = data.leaderboard || [];
      if (!list.length) {
        leaderboardList.innerHTML = '<li class="empty">لسه معملش حد نقط</li>';
        return;
      }
      leaderboardList.innerHTML = list
        .map(
          (u, i) => `
        <li>
          <span class="lb-rank">${i + 1}</span>
          <img class="lb-avatar" src="${u.picture || ""}" onerror="this.style.visibility='hidden'" />
          <span class="lb-name">${escapeHtml(u.name || "لاعب")}</span>
          <span class="lb-score">${u.score} نقطة</span>
        </li>`
        )
        .join("");
    } catch (_e) {
      /* تجاهل */
    }
  }

  function escapeHtml(str) {
    const div = document.createElement("div");
    div.textContent = str;
    return div.innerHTML;
  }

  // ---------- بداية التشغيل ----------

  resetBoard();
  checkSession();
  refreshLeaderboard();
  // بنستنى سكريبت جوجل يتحمّل قبل ما نجهّز الزرار.
  window.addEventListener("load", () => setTimeout(loadConfig, 300));
})();
