package io.github.alablan.stoneplus.host.ops;

/**
 * SSH Operation 实现目录.
 * <p>
 * 每个子包包含一个完整的 Operation:
 * <ul>
 *     <li>Config 类 (继承 {@code SshOperationConfig})</li>
 *     <li>Operation 类 (实现 {@code SshOperation<Config, Summary>})</li>
 *     <li>TargetResolver 类 (业务侧 {@code TargetResolver<Config>}, 由 Operation.targetResolver() 返回)</li>
 *     <li>ResultHandler 类 (业务侧 {@code ResultHandler<Config>}, 可选, 由 Operation.resultHandler() 返回)</li>
 *     <li>Task 类 (嵌套于 Operation 内, 实现 {@code SshTask}, 由 Operation.createTask() 创建)</li>
 * </ul>
 * <p>
 * 添加新 Operation 步骤:
 * <ol>
 *     <li>新建子包 (如 {@code myoperation})</li>
 *     <li>实现上述类 (ResultHandler 只在需要写库时提供)</li>
 *     <li>Operation 加 {@code @Component}, 框架自动注册到 {@code SshOperationRegistry}</li>
 *     <li>业务侧入口: 通用异步任务系统 {@code POST /tasks} (TaskController),
 *         或业务语义包装 Controller ({@code HostOperationController} / {@code AccountOperationController});
 *         同步内部/调试入口走 {@code POST /ssh/execute/{opName}}</li>
 * </ol>
 *
 * @author Yanglf
 */
