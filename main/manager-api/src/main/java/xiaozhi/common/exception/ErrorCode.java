package xiaozhi.common.exception;

/**
 * 错误编码，由5位数字组成，前2位为模块编码，后3位为业务编码
 * <p>
 * 如：10001（10代表系统模块，001代表业务代码）
 * </p>
 * Copyright (c) 人人开源 All rights reserved.
 * Website: https://www.renren.io
 */
public interface ErrorCode {
    int INTERNAL_SERVER_ERROR = 500;
    int UNAUTHORIZED = 401;
    int FORBIDDEN = 403;

    int NOT_NULL = 10001;
    int DB_RECORD_EXISTS = 10002;
    int PARAMS_GET_ERROR = 10003;
    int ACCOUNT_PASSWORD_ERROR = 10004;
    int ACCOUNT_DISABLE = 10005;
    int IDENTIFIER_NOT_NULL = 10006;
    int CAPTCHA_ERROR = 10007;
    int PHONE_NOT_NULL = 10008;
    int PASSWORD_ERROR = 10009;

    int SUPERIOR_DEPT_ERROR = 10011;
    int SUPERIOR_MENU_ERROR = 10012;
    int DATA_SCOPE_PARAMS_ERROR = 10013;
    int DEPT_SUB_DELETE_ERROR = 10014;
    int DEPT_USER_DELETE_ERROR = 10015;

    int UPLOAD_FILE_EMPTY = 10019;
    int TOKEN_NOT_EMPTY = 10020;
    int TOKEN_INVALID = 10021;
    int ACCOUNT_LOCK = 10022;

    int OSS_UPLOAD_FILE_ERROR = 10024;

    int REDIS_ERROR = 10027;
    int JOB_ERROR = 10028;
    int INVALID_SYMBOL = 10029;
    int PASSWORD_LENGTH_ERROR = 10030;
    int PASSWORD_WEAK_ERROR = 10031;
    int DEL_MYSELF_ERROR = 10032;
    int DEVICE_CAPTCHA_ERROR = 10033;

    // 参数校验相关错误码
    int PARAM_VALUE_NULL = 10034;
    int PARAM_TYPE_NULL = 10035;
    int PARAM_TYPE_INVALID = 10036;
    int PARAM_NUMBER_INVALID = 10037;
    int PARAM_BOOLEAN_INVALID = 10038;
    int PARAM_ARRAY_INVALID = 10039;
    int PARAM_JSON_INVALID = 10040;

    int OTA_DEVICE_NOT_FOUND = 10041;
    int OTA_DEVICE_NEED_BIND = 10042;

    // 新增错误编码
    int DELETE_DATA_FAILED = 10043;
    int USER_NOT_LOGIN = 10044;
    int WEB_SOCKET_CONNECT_FAILED = 10045;
    int VOICE_PRINT_SAVE_ERROR = 10046;
    int TODAY_SMS_LIMIT_REACHED = 10047;
    int OLD_PASSWORD_ERROR = 10048;
    int INVALID_LLM_TYPE = 10049;
    int TOKEN_GENERATE_ERROR = 10050;
    int RESOURCE_NOT_FOUND = 10051;

    // 新增错误编码
    int DEFAULT_AGENT_NOT_FOUND = 10052;
    int AGENT_NOT_FOUND = 10053;
    int VOICEPRINT_API_NOT_CONFIGURED = 10054;
    int SMS_SEND_FAILED = 10055;
    int SMS_CONNECTION_FAILED = 10056;
    int AGENT_VOICEPRINT_CREATE_FAILED = 10057;
    int AGENT_VOICEPRINT_UPDATE_FAILED = 10058;
    int AGENT_VOICEPRINT_DELETE_FAILED = 10059;
    int SMS_SEND_TOO_FREQUENTLY = 10060;
    int ACTIVATION_CODE_EMPTY = 10061;
    int ACTIVATION_CODE_ERROR = 10062;
    int DEVICE_ALREADY_ACTIVATED = 10063;
    // 默认模型删除错误
    int DEFAULT_MODEL_DELETE_ERROR = 10064;
    // 登录相关错误码
    int ADD_DATA_FAILED = 10065; // 新增数据失败
    int UPDATE_DATA_FAILED = 10066; // 修改数据失败
    int SMS_CAPTCHA_ERROR = 10067; // 短信验证码错误
    int MOBILE_REGISTER_DISABLED = 10068; // 未开启手机注册
    int USERNAME_NOT_PHONE = 10069; // 用户名不是手机号码
    int PHONE_ALREADY_REGISTERED = 10070; // 手机号码已注册
    int PHONE_NOT_REGISTERED = 10071; // 手机号码未注册
    int USER_REGISTER_DISABLED = 10072; // 不允许用户注册
    int RETRIEVE_PASSWORD_DISABLED = 10073; // 未开启找回密码功能
    int PHONE_FORMAT_ERROR = 10074; // 手机号码格式不正确
    int SMS_CODE_ERROR = 10075; // 手机验证码错误

    // 字典类型相关错误码
    int DICT_TYPE_NOT_EXIST = 10076; // 字典类型不存在
    int DICT_TYPE_DUPLICATE = 10077; // 字典类型编码重复

    // 资源处理相关错误码
    int RESOURCE_READ_ERROR = 10078; // 读取资源失败

    // 邮件相关错误码
    int EMAIL_SEND_FAILED = 10402; // 邮件发送失败
    int EMAIL_CONNECTION_FAILED = 10403; // 邮件连接建立失败
    int EMAIL_FORMAT_ERROR = 10404; // 邮箱格式不正确

    // 智能体相关错误码
    int LLM_INTENT_PARAMS_MISMATCH = 10079; // LLM大模型和Intent意图识别，选择参数不匹配

    // 声纹相关错误码
    int VOICEPRINT_ALREADY_REGISTERED = 10080; // 此声音声纹已经注册
    int VOICEPRINT_DELETE_ERROR = 10081; // 删除声纹出现错误
    int VOICEPRINT_UPDATE_NOT_ALLOWED = 10082; // 声纹修改不允许，声音已注册
    int VOICEPRINT_UPDATE_ADMIN_ERROR = 10083; // 修改声纹错误，请联系管理员
    int VOICEPRINT_API_URI_ERROR = 10084; // 声纹接口地址错误
    int VOICEPRINT_AUDIO_NOT_BELONG_AGENT = 10085; // 音频数据不属于智能体
    int VOICEPRINT_AUDIO_EMPTY = 10086; // 音频数据为空
    int VOICEPRINT_REGISTER_REQUEST_ERROR = 10087; // 声纹保存请求失败
    int VOICEPRINT_REGISTER_PROCESS_ERROR = 10088; // 声纹保存处理失败
    int VOICEPRINT_UNREGISTER_REQUEST_ERROR = 10089; // 声纹注销请求失败
    int VOICEPRINT_UNREGISTER_PROCESS_ERROR = 10090; // 声纹注销处理失败
    int VOICEPRINT_IDENTIFY_REQUEST_ERROR = 10091; // 声纹识别请求失败

    int LLM_NOT_EXIST = 10092; // 设置的LLM不存在
    int MODEL_REFERENCED_BY_AGENT = 10093; // 该模型配置已被智能体引用，无法删除
    int LLM_REFERENCED_BY_INTENT = 10094; // 该LLM模型已被意图识别配置引用，无法删除

    // 服务端管理相关错误码
    int INVALID_SERVER_ACTION = 10095; // 无效服务端操作
    int SERVER_WEBSOCKET_NOT_CONFIGURED = 10096; // 未配置服务端WebSocket地址
    int TARGET_WEBSOCKET_NOT_EXIST = 10097; // 目标WebSocket地址不存在

    // 参数验证相关错误码
    int WEBSOCKET_URLS_EMPTY = 10098; // WebSocket地址列表不能为空
    int WEBSOCKET_URL_LOCALHOST = 10099; // WebSocket地址不能使用localhost或127.0.0.1
    int WEBSOCKET_URL_FORMAT_ERROR = 10100; // WebSocket地址格式不正确
    int WEBSOCKET_CONNECTION_FAILED = 10101; // WebSocket连接测试失败
    int OTA_URL_EMPTY = 10102; // OTA地址不能为空
    int OTA_URL_LOCALHOST = 10103; // OTA地址不能使用localhost或127.0.0.1
    int OTA_URL_PROTOCOL_ERROR = 10104; // OTA地址必须以http或https开头
    int OTA_URL_FORMAT_ERROR = 10105; // OTA地址必须以/ota/结尾
    int OTA_INTERFACE_ACCESS_FAILED = 10106; // OTA接口访问失败
    int OTA_INTERFACE_FORMAT_ERROR = 10107; // OTA接口返回内容格式不正确
    int OTA_INTERFACE_VALIDATION_FAILED = 10108; // OTA接口验证失败
    int MCP_URL_EMPTY = 10109; // MCP地址不能为空
    int MCP_URL_LOCALHOST = 10110; // MCP地址不能使用localhost或127.0.0.1
    int MCP_URL_INVALID = 10111; // 不是正确的MCP地址
    int MCP_INTERFACE_ACCESS_FAILED = 10112; // MCP接口访问失败
    int MCP_INTERFACE_FORMAT_ERROR = 10113; // MCP接口返回内容格式不正确
    int MCP_INTERFACE_VALIDATION_FAILED = 10114; // MCP接口验证失败
    int VOICEPRINT_URL_EMPTY = 10115; // 声纹接口地址不能为空
    int VOICEPRINT_URL_LOCALHOST = 10116; // 声纹接口地址不能使用localhost或127.0.0.1
    int VOICEPRINT_URL_INVALID = 10117; // 不是正确的声纹接口地址
    int VOICEPRINT_URL_PROTOCOL_ERROR = 10118; // 声纹接口地址必须以http或https开头
    int VOICEPRINT_INTERFACE_ACCESS_FAILED = 10119; // 声纹接口访问失败
    int VOICEPRINT_INTERFACE_FORMAT_ERROR = 10120; // 声纹接口返回内容格式不正确
    int VOICEPRINT_INTERFACE_VALIDATION_FAILED = 10121; // 声纹接口验证失败
    int MQTT_SECRET_EMPTY = 10122; // mqtt密钥不能为空
    int MQTT_SECRET_LENGTH_INSECURE = 10123; // mqtt密钥长度不安全
    int MQTT_SECRET_CHARACTER_INSECURE = 10124; // mqtt密钥必须同时包含大小写字母
    int MQTT_SECRET_WEAK_PASSWORD = 10125; // mqtt密钥包含弱密码
    int DICT_LABEL_DUPLICATE = 10128; // 字典标签重复
    int SM2_KEY_NOT_CONFIGURED = 10129; // SM2密钥未配置
    int SM2_DECRYPT_ERROR = 10130; // SM2解密失败
    int MODEL_TYPE_PROVIDE_CODE_NOT_NULL = 10131; // modelType和provideCode不能为空

    // 聊天记录相关错误码
    int CHAT_HISTORY_NO_PERMISSION = 10132; // 没有权限查看该智能体的聊天记录
    int CHAT_HISTORY_SESSION_ID_NOT_NULL = 10133; // 会话ID不能为空
    int CHAT_HISTORY_AGENT_ID_NOT_NULL = 10134; // 智能体ID不能为空
    int CHAT_HISTORY_DOWNLOAD_FAILED = 10135; // 聊天记录下载失败
    int DOWNLOAD_LINK_EXPIRED = 10136; // 下载链接已过期或无效
    int DOWNLOAD_LINK_INVALID = 10137; // 下载链接无效
    int CHAT_ROLE_USER = 10138; // 用户角色
    int CHAT_ROLE_AGENT = 10139; // 智能体角色

    // 声音克隆相关错误码
    int VOICE_CLONE_AUDIO_EMPTY = 10140; // 音频文件不能为空
    int VOICE_CLONE_NOT_AUDIO_FILE = 10141; // 只支持音频文件
    int VOICE_CLONE_AUDIO_TOO_LARGE = 10142; // 音频文件大小不能超过10MB
    int VOICE_CLONE_UPLOAD_FAILED = 10143; // 上传失败
    int VOICE_CLONE_RECORD_NOT_EXIST = 10144; // 声音克隆记录不存在
    int VOICE_RESOURCE_INFO_EMPTY = 10145; // 音色资源信息不能为空
    int VOICE_RESOURCE_PLATFORM_NAME_EMPTY = 10146; // 平台名称不能为空
    int VOICE_RESOURCE_ID_EMPTY = 10147; // 音色ID不能为空
    int VOICE_RESOURCE_ACCOUNT_EMPTY = 10148; // 归属账号不能为空
    int VOICE_RESOURCE_DELETE_ID_EMPTY = 10149; // 删除的音色资源ID不能为空
    int VOICE_RESOURCE_NO_PERMISSION = 10150; // 您没有权限操作该记录
    int VOICE_CLONE_AUDIO_NOT_UPLOADED = 10151; // 请先上传音频文件
    int VOICE_CLONE_MODEL_CONFIG_NOT_FOUND = 10152; // 模型配置未找到
    int VOICE_CLONE_MODEL_TYPE_NOT_FOUND = 10153; // 模型类型未找到
    int VOICE_CLONE_TRAINING_FAILED = 10154; // 训练失败
    int VOICE_CLONE_HUOSHAN_CONFIG_MISSING = 10155; // 火山引擎缺少配置
    int VOICE_CLONE_RESPONSE_FORMAT_ERROR = 10156; // 响应格式错误
    int VOICE_CLONE_REQUEST_FAILED = 10157; // 请求失败
    int VOICE_CLONE_PREFIX = 10158; // 复刻音色前缀
    int VOICE_ID_ALREADY_EXISTS = 10159; // 音色ID已存在
    int VOICE_CLONE_HUOSHAN_VOICE_ID_ERROR = 10160; // 火山引擎音色ID格式错误

    // 设备相关错误码
    int MAC_ADDRESS_ALREADY_EXISTS = 10161; // Mac地址已存在
    // 模型相关错误码
    int MODEL_PROVIDER_NOT_EXIST = 10162; // 供应器不存在

    // 知识库相关错误码
    int Knowledge_Base_RECORD_NOT_EXISTS = 10163; // 知识库记录不存在
    int RAG_CONFIG_NOT_FOUND = 10164; // RAG配置未找到
    int RAG_CONFIG_TYPE_ERROR = 10165; // RAG配置类型错误
    int RAG_DEFAULT_CONFIG_NOT_FOUND = 10166; // 默认RAG配置未找到
    int RAG_API_ERROR = 10167; // RAG调用失败
    int UPLOAD_FILE_ERROR = 10168; // 上传文件失败
    int NO_PERMISSION = 10169; // 没有权限
    int KNOWLEDGE_BASE_NAME_EXISTS = 10170; // 同名知识库已存在
    int RAG_API_ERROR_URL_NULL = 10171; // RAG配置中base_url为空，请完善配置
    int RAG_API_ERROR_API_KEY_NULL = 10172; // RAG配置中api_key为空，请完善配置
    int RAG_API_ERROR_API_KEY_INVALID = 10173; // RAG配置中api_key包含占位符，请替换为实际的API密钥
    int RAG_API_ERROR_URL_INVALID = 10174; // RAG配置中base_url格式不正确，请检查协议是否正确
    int RAG_DATASET_ID_NOT_NULL = 10176; // RAG配置中dataset_id不能为空
    int RAG_MODEL_ID_NOT_NULL = 10177; // RAG配置中model_id不能为空
    int RAG_DATASET_ID_AND_MODEL_ID_NOT_NULL = 10178; // RAG配置中dataset_id和model_id不能为空
    int RAG_FILE_NAME_NOT_NULL = 10179; // 文件名称不能为空
    int RAG_FILE_CONTENT_EMPTY = 10180; // 文件内容不能为空

    // 设备相关错误码（补充）
    int MCA_NOT_NULL = 10175; // mac地址不能为空

    // 音色克隆（补充）
    int VOICE_CLONE_NAME_NOT_NULL = 10181; // 音色克隆名称不能为空
    int VOICE_CLONE_AUDIO_NOT_FOUND = 10182; // 音色克隆音频不存在

    // 智能体模板相关错误码(补充)
    int AGENT_TEMPLATE_NOT_FOUND = 10183; // 默认智能体未找到

    // 知识库适配器相关错误码
    int RAG_ADAPTER_TYPE_NOT_SUPPORTED = 10184; // 不支持的适配器类型
    int RAG_CONFIG_VALIDATION_FAILED = 10185; // RAG配置验证失败
    int RAG_ADAPTER_CREATION_FAILED = 10186; // 适配器创建失败
    int RAG_ADAPTER_INIT_FAILED = 10187; // 适配器初始化失败
    int RAG_ADAPTER_CONNECTION_FAILED = 10188; // 适配器连接测试失败
    int RAG_ADAPTER_OPERATION_FAILED = 10189; // 适配器操作失败
    int RAG_ADAPTER_NOT_FOUND = 10190; // 适配器未找到
    int RAG_ADAPTER_CACHE_ERROR = 10191; // 适配器缓存错误
    int RAG_ADAPTER_TYPE_NOT_FOUND = 10192; // 适配器类型未找到

    // 设备工具相关错误码
    int DEVICE_ID_NOT_NULL = 10193; // 设备ID不能为空
    int DEVICE_NOT_EXIST = 10194; // 设备不存在
    int OTA_UPLOAD_COUNT_EXCEED = 10195; // OTA上传次数超过限制

    // 智能体标签相关错误码
    int AGENT_TAG_NAME_DUPLICATE = 10196; // 标签名称已存在
    int AGENT_TAG_NAME_EMPTY = 10197; // 标签名称不能为空
    int AGENT_TAG_NOT_EXIST = 10198; // 标签不存在

    int RAG_DOCUMENT_PARSING_DELETE_ERROR = 10199; // 文档解析中，禁止删除

    // 智能体MCP相关错误码
    int MCP_ACCESS_POINT_ADDRESS_NO_PERMISSION = 10200; // 没有权限查看该智能体的MCP接入点地址
    int MCP_ACCESS_POINT_ADDRESS_NOT_CONFIGURED = 10201; // 请联系管理员进入参数管理配置mcp接入点地址
    int MCP_ACCESS_POINT_TOOLS_LIST_NO_PERMISSION = 10202; // 没有权限查看该智能体的MCP工具列表

    // 替换词相关错误码
    int CORRECT_WORD_FILE_NAME_EXISTS = 10203; // 文件名已存在
    int FILE_SIZE_OVER_LIMIT = 10204; // 文件大小超过限制

    // AI宠物相关错误码
    int PET_DEVICE_NOT_FOUND = 10205; // 宠物关联的设备不存在
    int PET_ALREADY_EXISTS = 10206; // 该账号已创建过宠物
    int PET_NOT_FOUND = 10207; // 宠物不存在
    int PET_NO_PERMISSION = 10208; // 没有权限操作该宠物
    int PET_ALREADY_HATCHED = 10209; // 已破壳，不能再做修炼动作
    int PET_HATCH_TIME_NOT_REACHED = 10214; // 还未到破壳时间，请耐心等待
    int PET_COLLECTION_CARD_LIMIT_REACHED = 10222; // 收藏卡已集齐(10/10)

    // AI伴侣相关错误码
    int COMPANION_NOT_FOUND = 10210; // 伴侣不存在
    int COMPANION_ALREADY_EXISTS = 10211; // 该设备已创建过伴侣
    int COMPANION_INVALID_CHARACTER = 10212; // 无效的角色编码

    // 支付相关错误码
    int PAY_CHANNEL_NOT_AVAILABLE = 10300; // 支付渠道不可用
    int PAY_ORDER_NOT_FOUND = 10301; // 订单不存在
    int PAY_ORDER_AMOUNT_MISMATCH = 10302; // 订单金额不一致
    int PAY_ORDER_DUPLICATE = 10303; // 重复下单，请稍后再试
    int PAY_SIGN_INVALID = 10304; // 支付签名校验失败
    int PAY_REFUND_FAILED = 10305; // 退款失败
    int PAY_ORDER_STATUS_INVALID = 10306; // 订单状态不允许该操作
    int PAY_PRODUCT_INVALID = 10307; // 商品信息无效
    int PAY_OPENID_REQUIRED = 10308; // 缺少微信openid，无法发起支付

    // 订阅相关错误码
    int SUBSCRIPTION_PLAN_NOT_FOUND = 10310; // 订阅档位不存在
    int SUBSCRIPTION_NOT_ACTIVE = 10311; // 当前没有生效的订阅
    int SUBSCRIPTION_FEATURE_DENIED = 10312; // 当前订阅未包含该能力
    int SUBSCRIPTION_DOWNGRADE_DENIED = 10313; // 不允许降级订阅

    // 道具相关错误码
    int ITEM_SKU_NOT_FOUND = 10320; // 道具不存在
    int ITEM_INSUFFICIENT = 10321; // 道具数量不足
    int ITEM_CONSUME_FAILED = 10322; // 道具消耗失败

    // 星星罐相关错误码
    int STAR_BALANCE_INSUFFICIENT = 10340; // 星星余额不足
    int STAR_REF_ID_REQUIRED = 10341; // 缺少业务单号(refId)
    int STAR_AMOUNT_INVALID = 10342; // 星星数量必须为正整数

    // 游戏管理相关错误码
    int GAME_NOT_FOUND = 10350; // 游戏不存在
    int GAME_TYPE_NOT_EXIST = 10351; // 游戏类型不存在
    int GAME_ENTRANCE_REQUIRED = 10352; // 至少选择一个游戏入口
    int GAME_ENTRANCE_INVALID = 10353; // 非法的游戏入口: {0}
    int GAME_EARN_STARS_NEGATIVE = 10354; // 赚取星星数不能为负数
    int GAME_CONSUME_STARS_NEGATIVE = 10355; // 消耗星星数不能为负数
    int GAME_DAILY_LIMIT_NEGATIVE = 10356; // 每日次数上限不能为负数
    int GAME_TYPE_ALREADY_EXISTS = 10357; // 该游戏类型已存在，不允许重复创建
    int GAME_EARN_CONSUME_CONFLICT = 10358; // 赚取星星数与消耗星星数不能同时大于零
    int GAME_CATEGORY_INVALID = 10359; // 未知的游戏分类: {0}

    // 游戏外部链接相关错误码（10396 起独立小区间，避开并行开发的游戏结算与小纸条号段）
    int GAME_JUMP_URL_REQUIRED = 10396; // 外部游戏必须配置跳转链接
    int GAME_JUMP_URL_INVALID = 10397; // 跳转链接必须是完整的 HTTPS 地址
    int GAME_EXTERNAL_SETTLEMENT_FORBIDDEN = 10398; // 外部游戏不支持星星奖励、扣费与次数限制
    int GAME_RESERVED_TYPE_INTERNAL_ONLY = 10399; // 该游戏类型为原生玩法，只能配置为内部游戏

    // 游戏星星结算相关错误码（10368 起，避开 10358-10367 给其他游戏结算票使用，避免并行开发冲突）
    int GAME_CHARGE_SESSION_REQUIRED = 10368; // 缺少局次业务单号(playSessionId)
    int GAME_DISABLED = 10369; // 游戏已停用
    int GAME_STAR_CONFIG_CONFLICT = 10375; // 游戏奖励与消费配置冲突，需修正后才能结算

    // 小物件管理相关错误码（10360 起独立连续区间，接在游戏管理 1035x 之后）
    int SMALL_OBJECT_NOT_FOUND = 10360; // 物件不存在
    int SMALL_OBJECT_TYPE_NOT_EXIST = 10361; // 物件类型不存在
    int SMALL_OBJECT_TYPE_ALREADY_USED = 10362; // 该物件类型已被占用
    int SMALL_OBJECT_IMAGE_REQUIRED = 10363; // 物件图片不能为空
    int SMALL_OBJECT_STORY_REQUIRED = 10364; // 物件故事不能为空
    int SMALL_OBJECT_STORY_TOO_LONG = 10365; // 物件故事最多2000字
    int SMALL_OBJECT_STATUS_INVALID = 10366; // 物件状态只能为启用或停用

    // 听你说题库相关错误码（10370 起独立连续区间，接在小物件管理 1036x 之后）
    // 10370-10371 题库通用（组/题不存在）；10372-10374 题库导入（ticket 03）；10380-10381 编辑判重（避开并行开发段）
    int LISTEN_GROUP_NOT_FOUND = 10370; // 题目分组不存在
    int LISTEN_QUESTION_NOT_FOUND = 10371; // 题目不存在
    int LISTEN_CATEGORY_NOT_EXIST = 10372; // 题目大类不存在
    int LISTEN_IMPORT_CONFLICT = 10373; // 题库导入存在重复数据
    int LISTEN_IMPORT_INVALID_FORMAT = 10374; // 题库导入文件格式非法
    int LISTEN_GROUP_NAME_DUPLICATE = 10380; // 同一大类下已存在同名题目分组
    int LISTEN_QUESTION_TEXT_DUPLICATE = 10381; // 同一题目分组下已存在相同题干的题目
    int LISTEN_ALL_ANSWERED = 10382; // 所有题目分组都已答过，无题可抽
    int LISTEN_CUSTOM_TEXT_TOO_LONG = 10383; // 自定义文本答案最多200字
    int LISTEN_DAILY_LIMIT_REACHED = 10384; // 今日答题组数已用完

    // 小纸条（每日内容）错误码，独立号段，不复用题库号段
    int DAILY_NOTE_NOT_FOUND = 10385; // 小纸条不存在
    int DAILY_NOTE_DATE_CONFLICT = 10386; // 该日期已存在小纸条
    int DAILY_NOTE_INVALID_DATE = 10387; // 日期必须是合法的完整年月日
    int DAILY_NOTE_TITLE_REQUIRED = 10388; // 标题不能为空
    int DAILY_NOTE_TITLE_TOO_LONG = 10389; // 标题最多50字
    int DAILY_NOTE_CONTENT_REQUIRED = 10390; // 正文不能为空
    int DAILY_NOTE_CONTENT_TOO_LONG = 10391; // 正文最多200字
    int DAILY_NOTE_SOLAR_TERM_TOO_LONG = 10392; // 节气最多50字

    // 小纸条 JSON 导入错误码（10393-10395，延续小纸条 1038x 号段）
    int DAILY_NOTE_IMPORT_CONFLICT = 10393; // 导入与并发写入日期冲突，整批回滚
    int DAILY_NOTE_IMPORT_INVALID = 10394; // 导入文件存在无效条目（详见逐行错误明细）
    int DAILY_NOTE_IMPORT_INVALID_FORMAT = 10395; // 导入文件格式非法（空文件/非JSON/非UTF-8/超限等）

    // OSS相关错误码
    int OSS_DOWNLOAD_FILE_ERROR = 10400; // OSS下载文件失败
    int OSS_DELETE_FILE_ERROR = 10401; // OSS删除文件失败

    // 用户资料相关错误码
    int NICKNAME_TOO_LONG = 10215; // 昵称最多16个字符
    int NICKNAME_SENSITIVE = 10216; // 昵称含有不适合的内容
    int INVALID_GENDER = 10217; // 性别格式错误
    int INVALID_MBTI = 10218; // MBTI类型错误
    int INVALID_BIRTHDAY = 10219; // 生日格式错误
    int AVATAR_FILE_TYPE_ERROR = 10220; // 头像文件类型错误，仅支持jpg/png/webp
    int CITY_TOO_LONG = 10221; // 城市最多32个字符
    int IMAGE_FILE_TYPE_ERROR = 10222; // 图片文件类型错误
    int INVALID_AGE_RANGE = 10223; // 年龄区间错误
    int WECHAT_PHONE_REQUIRED = 10228; // 破壳后需绑定手机号才能继续

    // AI生图相关错误码
    int IMAGE_GEN_QUOTA_EXCEEDED = 10224; // 今日生成次数已用完，明天再来吧
    int IMAGE_GEN_TASK_NOT_FOUND = 10225; // 生成任务不存在
    int IMAGE_GEN_PHOTO_URL_INVALID = 10226; // 图片地址不合法
    int IMAGE_GEN_CHECK_SUBMIT_FAILED = 10227; // 内容安全校验提交失败，请稍后再试
    int IMAGE_GEN_SCENE_UNAVAILABLE = 10234; // 当前场景暂不可用
    int IMAGE_GEN_REQUEST_CONFLICT = 10235; // 相同请求标识提交了不同内容

    // 免费宠物重逢相关错误码
    int REUNION_OFFER_INVALID = 10230; // 重逢资格失效、已换宠、来源不符或标识无效
    int REUNION_CONFLICT = 10231; // 已用资格提交了不同内容
    int REUNION_PET_UNAVAILABLE = 10232; // 已核销的新宠物不再可见
    // 宠物相遇信息校验
    int PET_ENCOUNTER_INVALID = 10233; // 选蛋或相遇参数不合法

    // 用户反馈相关错误码
    int FEEDBACK_SUBMIT_TOO_FREQUENTLY = 10330; // 反馈提交过于频繁，请稍后再试
    int FEEDBACK_NOT_FOUND = 10331; // 反馈记录不存在

    // 一起画：仅服务端验证局次并结算，不接受通用客户端发星请求。
    int DRAWING_PET_REQUIRED = 10420; // 请先选择已领取且已破壳的宠物
    int DRAWING_DAILY_LIMIT = 10421; // 今日一起画次数已用完
    int DRAWING_SESSION_NOT_FOUND = 10422; // 绘画局次不存在或不属于当前用户
    int DRAWING_PRICE_CHANGED = 10424; // 开局费用已变化，请重新确认
    int DRAWING_REQUEST_INVALID = 10425; // 开局请求不合法或幂等标识冲突

    // PDC NFC 实物生产域错误码
    int PDC_NFC_FEATURE_DISABLED = 10500; // NFC 功能未开启
    int PDC_NFC_MODEL_ID_NOT_CONFIGURED = 10501; // NFC 模型ID未配置
    int PDC_NFC_RELEASE_NOT_READY = 10502; // NFC 发布就绪开关未开（release-ready）
    int PDC_NFC_CRYPTO_NOT_CONFIGURED = 10503; // NFC 密钥未配置
    int PDC_NFC_INVALID_STATE = 10504; // NFC 状态转换不合法
    int PDC_NFC_ASSET_NOT_FOUND = 10505; // NFC 资产不存在
    int PDC_NFC_ASSET_UNAVAILABLE = 10506; // NFC 资产不可用
    int PDC_NFC_ASSET_ALREADY_CLAIMED = 10507; // NFC 资产已被领取
    int PDC_NFC_IDEMPOTENCY_CONFLICT = 10508; // NFC 幂等冲突
    int PDC_NFC_BATCH_NOT_FOUND = 10509; // NFC 批次不存在
    int PDC_NFC_JOB_NOT_FOUND = 10510; // NFC 任务不存在
    int PDC_NFC_JOB_CONFLICT = 10511; // NFC 任务冲突
    int PDC_NFC_WECHAT_NFC_ERROR = 10512; // 微信 NFC 接口错误
    int PDC_NFC_CSV_FORMAT_ERROR = 10513; // CSV 格式错误
    int PDC_NFC_CSV_CONTENT_MISMATCH = 10514; // CSV 内容不匹配
    int PDC_NFC_BULK_LIMIT_EXCEEDED = 10515; // 批量操作超限
    int PDC_NFC_PHONE_REQUIRED = 10516; // 需要手机号
    int PDC_NFC_RATE_LIMITED = 10517; // 操作频率受限
    int PDC_NFC_INVALID_PROTOTYPE = 10518; // 无效的原型编码
    int PDC_NFC_INVALID_MODEL_ID = 10519; // 无效的模型ID
    int PDC_NFC_WRITE_RESULT_CONFLICT = 10520; // 写卡结果冲突
    int PDC_NFC_RELEASE_EVIDENCE_MISSING = 10521; // 缺少当前版本的发布证据（需在商品类型管理登记）
    int PDC_NFC_NO_AVAILABLE_ASSETS = 10522; // 批次内没有可处理状态的资产
    int PDC_NFC_ASSET_DATA_INCONSISTENT = 10523; // 资产数据不一致（记录缺失或 Scheme 加密字段不完整）
    int PDC_NFC_INVALID_JOB_MODE = 10524; // 写卡任务模式无效
    int PDC_NFC_JOB_MODE_MISMATCH = 10525; // 操作与写卡任务模式不符（工厂CSV/手动通道互斥）
    int PDC_NFC_ASSET_NOT_LOCKED = 10526; // 手动模式资产未锁卡，禁止入库
    int PDC_NFC_LOCK_NOT_VERIFIED = 10527; // 手动模式资产锁后未完成触碰复验，禁止入库
    int PDC_NFC_LOCK_DECLARATION_REQUIRED = 10528; // 免检放行必须确认代工厂已锁卡声明

    // 知识库参数校验使用独立编号，避免和蛋宝宝客户端的 10205 冲突。
    int PARAM_VALIDATE_FAILED = 10229; // 参数校验失败（数量超限、文档归属无法确认）
}
