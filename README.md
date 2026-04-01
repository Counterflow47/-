这是一份为你精简后的 README 文件，只保留了项目结构说明和在 IDEA 中的运行步骤，看起来更加清晰简洁：

***

# Java Web Chatroom (网页版聊天室)

本项目是一个基于“网页客户端 + Java 后端”的网络通信程序。前端使用 HTML/JS/CSS，后端使用 Java 提供服务，双方通过 HTTP 进行通信交互。

## 一、项目结构

```text
java_web_chatroom_bundle/
├── src/
│   └── TCP/
│       ├── Server.java
│       └── ServerThread.java
└── web/
    ├── index.html
    ├── style.css
    └── app.js
```

## 二、在 IntelliJ IDEA 中运行

1. 打开 IntelliJ IDEA，选择 `Open`。
2. 找到并打开本项目的根目录 `java_web_chatroom_bundle`。
3. 在左侧项目目录树中，展开找到 `src/TCP/Server.java` 文件。
4. 右键点击 `Server.java` 代码区，选择 `Run 'Server.main()'` 启动服务器。
5. 等待控制台提示启动成功后，打开浏览器访问：`http://localhost:9999/` 即可进入并使用聊天室客户端。