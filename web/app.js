const state = {
    token: localStorage.getItem('chat_token') || '',
    username: localStorage.getItem('chat_username') || '',
    lastMessageId: 0,
    pollTimer: null,
    isSending: false,
};

const loginPanel = document.getElementById('loginPanel');
const chatPanel = document.getElementById('chatPanel');
const usernameInput = document.getElementById('usernameInput');
const joinBtn = document.getElementById('joinBtn');
const loginError = document.getElementById('loginError');
const currentUser = document.getElementById('currentUser');
const onlineCount = document.getElementById('onlineCount');
const onlineUsers = document.getElementById('onlineUsers');
const messageList = document.getElementById('messageList');
const messageInput = document.getElementById('messageInput');
const sendBtn = document.getElementById('sendBtn');
const logoutBtn = document.getElementById('logoutBtn');
const statusText = document.getElementById('statusText');

function setStatus(text) {
    statusText.textContent = text;
}

function showLogin(message = '') {
    loginPanel.classList.remove('hidden');
    chatPanel.classList.add('hidden');
    loginError.textContent = message;
    setStatus('未连接');
}

function showChat() {
    loginPanel.classList.add('hidden');
    chatPanel.classList.remove('hidden');
    currentUser.textContent = state.username || '未登录';
    setStatus('已连接');
}

function saveSession(token, username) {
    state.token = token;
    state.username = username;
    localStorage.setItem('chat_token', token);
    localStorage.setItem('chat_username', username);
}

function clearSession() {
    state.token = '';
    state.username = '';
    state.lastMessageId = 0;
    localStorage.removeItem('chat_token');
    localStorage.removeItem('chat_username');
    if (state.pollTimer) {
        clearInterval(state.pollTimer);
        state.pollTimer = null;
    }
}

async function request(url, options = {}) {
    const response = await fetch(url, options);
    return response.json();
}

async function checkSession() {
    if (!state.token) {
        showLogin();
        return;
    }

    try {
        const data = await request(`/api/session?token=${encodeURIComponent(state.token)}`);
        if (!data.success) {
            clearSession();
            showLogin();
            return;
        }
        state.username = data.username;
        showChat();
        startPolling();
        await fetchMessages();
    } catch (error) {
        showLogin('无法连接到服务器，请先启动 Java 服务端');
    }
}

async function registerUser() {
    const username = usernameInput.value.trim();
    loginError.textContent = '';

    if (!username) {
        loginError.textContent = '请输入昵称';
        return;
    }

    joinBtn.disabled = true;
    joinBtn.textContent = '进入中...';

    try {
        const body = new URLSearchParams({ username });
        const data = await request('/api/register', {
            method: 'POST',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' },
            body,
        });

        if (!data.success) {
            loginError.textContent = data.message || '进入聊天室失败';
            return;
        }

        saveSession(data.token, data.username);
        messageList.innerHTML = '';
        state.lastMessageId = 0;
        showChat();
        startPolling();
        await fetchMessages();
        usernameInput.value = '';
        messageInput.focus();
    } catch (error) {
        loginError.textContent = '注册失败，请确认服务端已启动';
    } finally {
        joinBtn.disabled = false;
        joinBtn.textContent = '进入聊天室';
    }
}

function startPolling() {
    if (state.pollTimer) {
        clearInterval(state.pollTimer);
    }
    state.pollTimer = setInterval(fetchMessages, 1500);
}

function createEmptyTip() {
    const div = document.createElement('div');
    div.className = 'empty-tip';
    div.textContent = '还没有聊天消息，来发送第一条吧。';
    return div;
}

function renderUsers(users) {
    onlineCount.textContent = String(users.length);
    onlineUsers.innerHTML = '';

    if (users.length === 0) {
        const li = document.createElement('li');
        li.className = 'online-user-item';
        li.textContent = '暂无在线成员';
        onlineUsers.appendChild(li);
        return;
    }

    users.forEach((name) => {
        const li = document.createElement('li');
        li.className = 'online-user-item';
        li.textContent = name;
        onlineUsers.appendChild(li);
    });
}

function renderMessage(message) {
    if (messageList.querySelector(`[data-id="${message.id}"]`)) {
        return;
    }

    if (messageList.querySelector('.empty-tip')) {
        messageList.innerHTML = '';
    }

    const item = document.createElement('div');
    item.className = 'message-item';
    item.dataset.id = String(message.id);

    if (message.type === 'system') {
        item.classList.add('system');
    } else if (message.username === state.username) {
        item.classList.add('self');
    }

    const meta = document.createElement('div');
    meta.className = 'message-meta';

    const name = document.createElement('span');
    name.textContent = message.type === 'system' ? '系统消息' : message.username;
    const time = document.createElement('span');
    time.textContent = message.time;

    meta.appendChild(name);
    meta.appendChild(time);

    const bubble = document.createElement('div');
    bubble.className = 'message-bubble';
    bubble.textContent = message.content;

    if (message.type !== 'system') {
        item.appendChild(meta);
    }
    item.appendChild(bubble);

    if (message.type === 'system') {
        const systemMeta = document.createElement('div');
        systemMeta.className = 'message-meta';
        systemMeta.textContent = message.time;
        item.appendChild(systemMeta);
    }

    messageList.appendChild(item);
}

async function fetchMessages() {
    if (!state.token) {
        return;
    }

    try {
        const data = await request(`/api/messages?since=${state.lastMessageId}&token=${encodeURIComponent(state.token)}`);
        if (!data.success) {
            clearSession();
            showLogin('会话已失效，请重新输入昵称');
            return;
        }

        renderUsers(data.users || []);

        if (!Array.isArray(data.messages) || data.messages.length === 0) {
            if (!messageList.children.length) {
                messageList.appendChild(createEmptyTip());
            }
            return;
        }

        let maxId = state.lastMessageId;
        const shouldStickToBottom = messageList.scrollHeight - messageList.scrollTop - messageList.clientHeight < 80;

        data.messages.forEach((message) => {
            renderMessage(message);
            if (message.id > maxId) {
                maxId = message.id;
            }
        });
        state.lastMessageId = maxId;

        if (shouldStickToBottom || data.messages.some(msg => msg.username === state.username)) {
            messageList.scrollTop = messageList.scrollHeight;
        }
    } catch (error) {
        setStatus('连接异常');
    }
}

async function sendMessage() {
    const content = messageInput.value.trim();
    if (!content || !state.token || state.isSending) {
        return;
    }

    state.isSending = true;
    sendBtn.disabled = true;

    try {
        const body = new URLSearchParams({ token: state.token, content });
        const data = await request('/api/send', {
            method: 'POST',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' },
            body,
        });

        if (!data.success) {
            setStatus(data.message || '发送失败');
            return;
        }

        messageInput.value = '';
        autoGrowTextarea();
        await fetchMessages();
        setStatus('已连接');
    } catch (error) {
        setStatus('发送失败');
    } finally {
        state.isSending = false;
        sendBtn.disabled = false;
    }
}

async function logout() {
    if (!state.token) {
        clearSession();
        showLogin();
        return;
    }

    try {
        const body = new URLSearchParams({ token: state.token });
        await fetch('/api/logout', {
            method: 'POST',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' },
            body,
            keepalive: true,
        });
    } catch (error) {
    }

    clearSession();
    messageList.innerHTML = '';
    onlineUsers.innerHTML = '';
    onlineCount.textContent = '0';
    showLogin();
}

function autoGrowTextarea() {
    messageInput.style.height = '54px';
    messageInput.style.height = `${Math.min(messageInput.scrollHeight, 140)}px`;
}

joinBtn.addEventListener('click', registerUser);
logoutBtn.addEventListener('click', logout);
sendBtn.addEventListener('click', sendMessage);
usernameInput.addEventListener('keydown', (event) => {
    if (event.key === 'Enter') {
        event.preventDefault();
        registerUser();
    }
});
messageInput.addEventListener('input', autoGrowTextarea);
messageInput.addEventListener('keydown', (event) => {
    if (event.key === 'Enter' && !event.shiftKey) {
        event.preventDefault();
        sendMessage();
    }
});

window.addEventListener('beforeunload', () => {
    if (!state.token) {
        return;
    }
    const body = new URLSearchParams({ token: state.token });
    navigator.sendBeacon('/api/logout', body);
});

checkSession();
